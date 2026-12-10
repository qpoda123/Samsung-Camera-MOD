package dev.qp.zoom;

import android.graphics.Rect;
import android.util.Log;
import android.util.Range;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** For Samsung Camera 14.1.01.17. */
public class Hook implements IXposedHookLoadPackage {
    static final float ONLY_ABOVE = 9f;  // leave small limits (e.g. front camera) alone

    private static final String PKG = "com.sec.android.app.camera.";
    private static final String PREFIX = "BACK_CAMERA_ZOOM_SHORTCUT_";
    // Settings, read once when Camera starts.
    private static float factorHigh = 2f, factorLow = 2f;
    private static boolean topButton = true, bottomButton = true, debug;
    private static boolean srFix;
    private static int horizon = -1; // HorizonLevelControl session key: -1 leave stock
    // Experimental: camera request key -> value, from the "overrides" setting.
    private static final Map<String, String> OVERRIDES = new HashMap<>();
    private static int upscaler = Upscaler.BICUBIC, sharpening = 1;
    private static final float[] SHARPEN = {0f, 0.5f, 1f, 1.8f};
    private static final float SR_MAX = 100f; // highest zoom super-resolution handles here

    // Raised maximum -> stock maximum (1000 = 1x), filled as limits are read.
    private static final Map<Integer, Integer> RAISED = new ConcurrentHashMap<>();

    private static volatile String spare;   // borrowed button, or null
    private static volatile int spareValue; // new maximum, 1000 = 1x
    private static volatile int stockValue; // original maximum

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object commandId(ClassLoader cl, String name) {
        Class<? extends Enum> ids = (Class<? extends Enum>)
                XposedHelpers.findClass(PKG + "interfaces.CommandId", cl);
        return Enum.valueOf(ids, name);
    }

    /** Picks the borrowed button for a raised maximum; returns false if not raised. */
    private static boolean prepare(int max) {
        Integer stock = RAISED.get(max);
        if (stock == null) {
            spare = null;
            return false;
        }
        spareValue = max;
        stockValue = stock;
        spare = PREFIX + (stockValue == 8000 ? "X6" : "X8"); // unused in the stock set
        return true;
    }

    private static void log(String message) {
        if (debug) {
            Log.i("ZoomMod", message);
            XposedBridge.log("ZoomMod: " + message);
        }
    }

    private static void loadSettings() {
        XSharedPreferences p = new XSharedPreferences("dev.qp.zoom", SettingsActivity.PREFS);
        factorHigh = p.getFloat("factorHigh", factorHigh);
        factorLow = p.getFloat("factorLow", factorLow);
        topButton = p.getBoolean("topButton", topButton);
        bottomButton = p.getBoolean("bottomButton", bottomButton);
        debug = p.getBoolean("debug", false);
        srFix = p.getBoolean("srFix", false);
        horizon = p.getInt("ov_horizon", -1);
        OVERRIDES.clear();
        for (String[] preset : SettingsActivity.PRESETS) {
            int value = p.getInt(preset[0], -1);
            if (value >= 0) OVERRIDES.put(preset[1], String.valueOf(value));
        }
        for (String line : p.getString("overrides", "").split("\\n")) {
            int eq = line.indexOf('=');
            if (eq > 0 && !line.trim().startsWith("#")) {
                OVERRIDES.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        }
        upscaler = p.getInt("upscaler", upscaler);
        sharpening = Math.max(0, Math.min(SHARPEN.length - 1, p.getInt("sharpening", sharpening)));
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!"com.sec.android.app.camera".equals(lp.packageName)) return;
        loadSettings();
        log("loaded, factors " + factorHigh + " / " + factorLow);
        ClassLoader cl = lp.classLoader;
        try {
            XposedHelpers.findAndHookMethod(PKG + "engine.request.CapabilityImpl", cl,
                    "getScalerAvailableMaxDigitalZoom", int.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = p.getResult(); // null if the method threw
                    if (!(r instanceof Float) || (Float) r <= ONLY_ABOVE) return;
                    float stock = (Float) r;
                    float factor = stock >= 100f ? factorHigh : factorLow;
                    if (factor <= 1f) return;
                    p.setResult(stock * factor);
                    RAISED.put(Math.round(stock * factor * 1000), Math.round(stock * 1000));
                }
            });

            // The app has buttons only for fixed maximums. Build the stock set,
            // then add one borrowed button for the new maximum.
            XposedHelpers.findAndHookMethod(PKG + "layer.keyscreen.zoom.ZoomPresenter", cl,
                    "addMaximumZoomLevelShortcuts", List.class, int.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (prepare((Integer) p.args[1])) p.args[1] = stockValue;
                }

                @SuppressWarnings("unchecked")
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (!bottomButton || spare == null || (Integer) p.args[1] != stockValue) return;
                    List<Object> buttons = (List<Object>) p.args[0];
                    Object id = commandId(cl, spare);
                    if (!buttons.contains(id)) buttons.add(id); // sorted by value afterwards
                }
            });

            // Top row: built per shooting mode, so append to the list it is given.
            Class<?> presenter = XposedHelpers.findClass(PKG + "layer.keyscreen.zoom.ZoomPresenter", cl);
            XposedBridge.hookAllMethods(presenter, "onRefreshPropertyRequested", new XC_MethodHook() {
                @SuppressWarnings("unchecked")
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    List<Object> list = (List<Object>) p.args[3];
                    if (!topButton || list == null || list.isEmpty() || !String.valueOf(p.args[1]).contains("LENS")) return;
                    Object engine = XposedHelpers.getObjectField(p.thisObject, "mEngine");
                    if (!prepare((Integer) XposedHelpers.callMethod(engine, "getMaxZoomLevel"))) return;
                    Object id = commandId(cl, spare);
                    for (Object item : list) {
                        if (id.equals(XposedHelpers.callMethod(item, "getCommandId"))) return;
                    }
                    List<Object> copy = new ArrayList<>(list);
                    copy.add(XposedHelpers.newInstance(XposedHelpers.findClass(
                            PKG + "layer.keyscreen.zoom.data.ZoomLensData", cl), id, spareValue));
                    p.args[3] = copy;
                    log("top row + " + spareValue);
                }
            });

            // Handle taps on the borrowed button ourselves: just zoom to its value.
            XposedBridge.hookAllMethods(presenter, "onZoomButtonClick", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    String s = spare;
                    if (s == null || !s.equals(((Enum<?>) p.args[0]).name())) return;
                    // Animated zoom, then refresh the zoom text and the highlighted buttons.
                    XposedHelpers.callMethod(p.thisObject, "onStartZoomTransitionRequested", spareValue);
                    Object view = XposedHelpers.getObjectField(p.thisObject, "mView");
                    XposedHelpers.callMethod(view, "updateZoomValue", spareValue);
                    p.setResult(true);
                }
            });

            // n4.g0.d(CommandId) supplies button values (obfuscated: 14.1.01.17 only).
            XposedHelpers.findAndHookMethod("n4.g0", cl, "d", PKG + "interfaces.CommandId",
                    new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    String s = spare;
                    if (s != null && p.args[0] != null && s.equals(((Enum<?>) p.args[0]).name())) {
                        p.setResult(spareValue);
                    }
                }
            });

            // The bar needs a tick count for the segment from the old to the new maximum.
            XposedHelpers.findAndHookMethod(PKG + "layer.keyscreen.zoom.widget.ZoomTickSlider", cl,
                    "initializeView", List.class, Map.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (spare == null) return;
                    Map<Object, Object> map = new HashMap<>((Map<?, ?>) p.args[1]);
                    map.put(new Range<Integer>(stockValue, spareValue), 10);
                    p.args[1] = map;
                }
            });
            // A top row tap also records a usage statistic, which throws for the
            // borrowed button ("Not supported commandId"). Skip it for that button.
            Class<?> lensPresenter = XposedHelpers.findClass(
                    PKG + "layer.keyscreen.zoom.lenslist.ZoomLensListPresenter", cl);
            XposedBridge.hookAllMethods(lensPresenter, "onSALogLensTypeRequested", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    String s = spare;
                    if (s != null && p.args[0] != null && s.equals(((Enum<?>) p.args[0]).name())) {
                        p.setResult(null);
                    }
                }
            });
            log("hooked");
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        if (!OVERRIDES.isEmpty() || horizon >= 0) {
            try {
                hookOverrides(cl);
                report("overrides: " + OVERRIDES);
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
        }
        if (srFix) {
            try {
                hookSuperResolution(cl);
                report("super-resolution fix on");
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
        }
    }

    /** Replaces the value of chosen camera request keys, keeping the type the app used. */
    private static Object convert(String text, Object original) {
        try {
            if (original instanceof Integer) return Integer.valueOf(text);
            if (original instanceof Float) return Float.valueOf(text);
            if (original instanceof Boolean) return Boolean.valueOf(text);
            if (original instanceof Byte) return Byte.valueOf(text);
            if (original instanceof Long) return Long.valueOf(text);
            if (original instanceof String) return text;
        } catch (NumberFormatException ignored) {
        }
        return original;
    }

    private static void hookOverrides(ClassLoader cl) {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (p.args.length != 2 || p.args[0] == null || p.args[1] == null) return;
                String name;
                try {
                    name = (String) XposedHelpers.callMethod(p.args[0], "getName");
                } catch (Throwable t) {
                    return;
                }
                String wanted = OVERRIDES.get(name);
                if (wanted == null) return;
                Object value = convert(wanted, p.args[1]);
                if (!value.equals(p.args[1])) {
                    report(name + ": " + p.args[1] + " -> " + value);
                    p.args[1] = value;
                }
            }
        };
        XposedHelpers.findAndHookMethod(PKG + "engine.request.MakerPublicSettings", cl, "set",
                "android.hardware.camera2.CaptureRequest$Key", Object.class, hook);
        // Settings applied when the camera session opens (e.g. adaptivePixelMode) come as one map.
        try {
            XposedHelpers.findAndHookMethod("com.samsung.android.camera.core2.maker.MakerBase", cl, "t2",
                    List.class, Map.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (!(p.args[1] instanceof Map)) return;
                    Map<Object, Object> changed = new java.util.LinkedHashMap<>();
                    for (Map.Entry<?, ?> e : ((Map<?, ?>) p.args[1]).entrySet()) {
                        Object value = e.getValue();
                        try {
                            String name = (String) XposedHelpers.callMethod(e.getKey(), "getName");
                            String wanted = OVERRIDES.get(name);
                            if (wanted != null && value != null) {
                                Object now = convert(wanted, value);
                                if (!now.equals(value)) {
                                    report("session " + name + ": " + value + " -> " + now);
                                    value = now;
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        changed.put(e.getKey(), value);
                    }
                    if (horizon >= 0) addHorizon(p.args[0], changed);
                    p.args[1] = changed;
                }
            });
        } catch (Throwable t) {
            report("session key hook not available: " + t);
        }
    }

    /** Adds the Qualcomm HorizonLevelControl session key if the camera lists it as available. */
    private static void addHorizon(Object availableNames, Map<Object, Object> changed) {
        try {
            String found = null;
            if (availableNames instanceof List) {
                for (Object n : (List<?>) availableNames) {
                    if (String.valueOf(n).endsWith("HorizonLevelControl")) found = String.valueOf(n);
                }
                report("available session keys: " + availableNames);
            }
            if (found == null) {
                report("HorizonLevelControl is not in the available session keys");
                return;
            }
            Object key = android.hardware.camera2.CaptureRequest.Key.class
                    .getConstructor(String.class, Class.class).newInstance(found, Byte.class);
            changed.put(key, (byte) horizon);
            report("session " + found + " = " + horizon);
        } catch (Throwable t) {
            report("could not add HorizonLevelControl: " + t);
        }
    }

    /** Written to logcat as well as the LSPosed log. */
    private static void report(String message) {
        Log.i("ZoomMod", message);
        XposedBridge.log("ZoomMod: " + message);
    }

    /** How far beyond SR_MAX the current shot of this node is; 1 if not beyond. */
    private static float beyond(Object node) {
        Object f = XposedHelpers.getAdditionalInstanceField(node, "zoomModFactor");
        return f == null ? 1f : (Float) f;
    }

    private static Rect widen(Rect r, float f) {
        int w = Math.round(r.width() * f), h = Math.round(r.height() * f);
        int left = Math.max(0, r.centerX() - w / 2), top = Math.max(0, r.centerY() - h / 2);
        return new Rect(left, top, left + w, top + h);
    }

    // Super-resolution fails on the tiny crop of shots above 100x. Run it as a 100x shot,
    // then crop and upscale its output to the chosen zoom before it is encoded.
    private static void hookSuperResolution(ClassLoader cl) {
        String name = "com.samsung.android.camera.core2.node.superResolutionRaw.arcsoft.v2.ArcSRRawNode";
        Class<?> node = XposedHelpers.findClass(name, cl);

        // Zoom ratio and crop region described to the library, rebuilt for every frame.
        XposedBridge.hookAllMethods(node, "buildExtraCaptureInfo", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                XposedHelpers.setAdditionalInstanceField(p.thisObject, "zoomModFactor", 1f);
                Object info = XposedHelpers.getObjectField(p.thisObject, "mSrRawExtraCaptureInfo");
                float zoom = XposedHelpers.getFloatField(info, "zoomRatio");
                if (zoom <= SR_MAX + 0.5f) return;
                float f = zoom / SR_MAX;
                XposedHelpers.setFloatField(info, "zoomRatio", SR_MAX);
                Rect crop = (Rect) XposedHelpers.getObjectField(info, "cropRegion");
                if (crop != null) XposedHelpers.setObjectField(info, "cropRegion", widen(crop, f));
                XposedHelpers.setAdditionalInstanceField(p.thisObject, "zoomModFactor", f);
            }
        });

        // The crop rectangle sent separately to the native library.
        XposedBridge.hookAllMethods(XposedHelpers.findClass(
                "com.samsung.android.camera.core2.node.Node", cl), "nativeCall", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (!node.isInstance(p.thisObject)) return;
                float f = beyond(p.thisObject);
                if (f <= 1f || p.args[0] != XposedHelpers.getStaticObjectField(node, "NATIVE_COMMAND_SET_CROP_INFO")) return;
                Object[] values = ((Object[]) p.args[1]).clone();
                for (int i = 0; i < values.length; i++) {
                    if (!(values[i] instanceof Rect)) continue;
                    Rect r = (Rect) values[i];
                    if (r.left <= 0 && r.top <= 0) continue; // the full base picture
                    values[i] = widen(r, f);
                    report("crop " + r + " -> " + values[i]);
                }
                p.args[1] = values;
            }
        });

        XposedBridge.hookAllMethods(node, "makeSuperResolution", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                float f = beyond(p.thisObject);
                Object buffer = p.getResult();
                if (f <= 1f || buffer == null) return;
                try {
                    upscale(buffer, f);
                } catch (Throwable t) { // includes running out of memory
                    report("upscale failed, photo left at 100x: " + t);
                }
            }
        });
    }

    private static void upscale(Object buffer, float f) {
        long start = System.currentTimeMillis();
        Object info = XposedHelpers.callMethod(buffer, "g");
        android.util.Size size = (android.util.Size) XposedHelpers.callMethod(info, "p");
        Object strides = XposedHelpers.callMethod(info, "r");
        int w = size.getWidth(), h = size.getHeight();
        int stride = (Integer) XposedHelpers.callMethod(strides, "getRowStride");
        int slice = (Integer) XposedHelpers.callMethod(strides, "getHeightSlice");
        int capacity = (Integer) XposedHelpers.callMethod(buffer, "capacity");
        if (stride < w || slice < h || capacity < (long) stride * slice * 3 / 2) {
            report("unexpected picture layout " + w + "x" + h + " " + stride + "/" + slice + " " + capacity);
            return;
        }
        int position = (Integer) XposedHelpers.callMethod(buffer, "position");
        byte[] data = new byte[capacity];
        XposedHelpers.callMethod(buffer, "rewind");
        XposedHelpers.callMethod(buffer, "get", (Object) data);
        byte[] result = Upscaler.zoom(data, w, h, stride, slice, f, upscaler, SHARPEN[sharpening]);
        XposedHelpers.callMethod(buffer, "rewind");
        XposedHelpers.callMethod(buffer, "put", (Object) result);
        XposedHelpers.callMethod(buffer, "position", position);
        report("upscaled " + w + "x" + h + " by " + f + " in " + (System.currentTimeMillis() - start) + " ms");
    }
}
