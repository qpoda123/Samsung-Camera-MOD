package dev.qp.zoom;

import android.util.Range;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** For Samsung Camera 14.1.01.17. */
public class Hook implements IXposedHookLoadPackage {
    static final float FACTOR = 2f;      // 100x -> 200x
    static final float ONLY_ABOVE = 9f;  // leave small limits (e.g. front camera) alone

    private static final String PKG = "com.sec.android.app.camera.";
    private static final String PREFIX = "BACK_CAMERA_ZOOM_SHORTCUT_";
    // Existing buttons that can be borrowed for the new maximum.
    private static final String[] SPARES = {"X50", "X8", "X6", "X4", "X12"};

    private static volatile String spare;   // borrowed button, or null
    private static volatile int spareValue; // new maximum, 1000 = 1x
    private static volatile int stockValue; // original maximum

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!"com.sec.android.app.camera".equals(lp.packageName)) return;
        XposedBridge.log("ZoomProbe: loaded");
        ClassLoader cl = lp.classLoader;
        try {
            XposedHelpers.findAndHookMethod(PKG + "engine.request.CapabilityImpl", cl,
                    "getScalerAvailableMaxDigitalZoom", int.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = p.getResult(); // null if the method threw
                    if (r instanceof Float && (Float) r > ONLY_ABOVE) p.setResult((Float) r * FACTOR);
                }
            });

            // The app has buttons only for fixed maximums. Build the stock set,
            // then add one borrowed button for the new maximum.
            XposedHelpers.findAndHookMethod(PKG + "layer.keyscreen.zoom.ZoomPresenter", cl,
                    "addMaximumZoomLevelShortcuts", List.class, int.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    spare = null;
                    int max = (Integer) p.args[1];
                    if (max <= ONLY_ABOVE * FACTOR * 1000) return; // was not raised
                    spareValue = max;
                    stockValue = Math.round(max / FACTOR);
                    p.args[1] = stockValue;
                }

                @SuppressWarnings({"unchecked", "rawtypes"})
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (spareValue <= 0 || (Integer) p.args[1] != stockValue) return;
                    List<Object> buttons = (List<Object>) p.args[0];
                    Class<? extends Enum> ids = (Class<? extends Enum>)
                            XposedHelpers.findClass(PKG + "interfaces.CommandId", cl);
                    for (String s : SPARES) {
                        Object id = Enum.valueOf(ids, PREFIX + s);
                        if (!buttons.contains(id)) {
                            spare = PREFIX + s;
                            buttons.add(id); // the app sorts the list by value afterwards
                            XposedBridge.log("ZoomProbe: " + s + " -> " + spareValue);
                            break;
                        }
                    }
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
            XposedBridge.log("ZoomProbe: hooked");
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }
}
