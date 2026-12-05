package dev.qp.zoom;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** For Samsung Camera 14.1.01.17. */
public class Hook implements IXposedHookLoadPackage {
    static final float FACTOR = 2f;      // 100x -> 200x
    static final float ONLY_ABOVE = 9f;  // leave small limits (e.g. front camera) alone

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!"com.sec.android.app.camera".equals(lp.packageName)) return;
        XposedBridge.log("ZoomProbe: loaded");
        try {
            XposedHelpers.findAndHookMethod(
                    "com.sec.android.app.camera.engine.request.CapabilityImpl", lp.classLoader,
                    "getScalerAvailableMaxDigitalZoom", int.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    Object r = p.getResult(); // null if the method threw
                    if (!(r instanceof Float)) return;
                    float old = (Float) r;
                    if (old > ONLY_ABOVE) p.setResult(old * FACTOR);
                    XposedBridge.log("ZoomProbe: type " + p.args[0] + " max " + old + " -> " + p.getResult());
                }
            });
            XposedBridge.log("ZoomProbe: hooked");
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }
}
