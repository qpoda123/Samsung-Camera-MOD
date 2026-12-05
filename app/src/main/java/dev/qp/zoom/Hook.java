package dev.qp.zoom;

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
        if (debug) XposedBridge.log("ZoomMod: " + message);
    }

    private static void loadSettings() {
        XSharedPreferences p = new XSharedPreferences("dev.qp.zoom", SettingsActivity.PREFS);
        factorHigh = p.getFloat("factorHigh", factorHigh);
        factorLow = p.getFloat("factorLow", factorLow);
        topButton = p.getBoolean("topButton", topButton);
        bottomButton = p.getBoolean("bottomButton", bottomButton);
        debug = p.getBoolean("debug", false);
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
    }
}
