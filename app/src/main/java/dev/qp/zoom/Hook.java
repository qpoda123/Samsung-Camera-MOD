package dev.qp.zoom;

import android.util.Range;

import java.util.ArrayList;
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
        if (max <= ONLY_ABOVE * FACTOR * 1000) {
            spare = null;
            return false;
        }
        spareValue = max;
        stockValue = Math.round(max / FACTOR);
        spare = PREFIX + (stockValue == 8000 ? "X6" : "X8"); // unused in the stock set
        return true;
    }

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
                    if (prepare((Integer) p.args[1])) p.args[1] = stockValue;
                }

                @SuppressWarnings("unchecked")
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (spare == null || (Integer) p.args[1] != stockValue) return;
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
                    if (list == null || list.isEmpty() || !String.valueOf(p.args[1]).contains("LENS")) return;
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
                    XposedBridge.log("ZoomProbe: top row + " + spareValue);
                }
            });

            // Handle taps on the borrowed button ourselves: just zoom to its value.
            XposedBridge.hookAllMethods(presenter, "onZoomButtonClick", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    String s = spare;
                    if (s == null || !s.equals(((Enum<?>) p.args[0]).name())) return;
                    // Same path as dragging the slider (stores and applies the value),
                    // then refresh the zoom text and the highlighted buttons.
                    XposedHelpers.callMethod(p.thisObject, "onScrollChanged", spareValue);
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
            // The top row has a self-check that throws s4.b (no selected button, or
            // values not ascending) and takes the app down. Log it and carry on.
            XC_MethodHook keepAlive = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Throwable t = p.getThrowable();
                    if (t == null || !"s4.b".equals(t.getClass().getName())) return;
                    XposedBridge.log("ZoomProbe: suppressed zoom list error: " + t.getMessage());
                    p.setResult(null);
                }
            };
            Class<?> lensList = XposedHelpers.findClass(
                    PKG + "layer.keyscreen.zoom.lenslist.ZoomLensListView", cl);
            XposedBridge.hookAllMethods(lensList, "validateZoomLensDataList", keepAlive);
            XposedBridge.hookAllMethods(lensList, "setButtonSelectionStatus", keepAlive);
            XposedBridge.log("ZoomProbe: hooked");
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }
}
