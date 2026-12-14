package com.panl.hook.backstyle;

import android.content.Context;
import android.provider.Settings;
import android.view.View;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Hides the SmartSideBar floating handle bar on ColorOS / Android 17+.
 */
final class FloatBarHooks {
    private static final String KEY_FLOATBAR_HIDE = "backstyle_floatbar_hide";
    private static final String FLOAT_BAR_MAIN_VIEW =
            "com.oplus.smartsidebar.permanent.floatbar.FloatBarMainView";

    private static volatile boolean sLoggedHidden;

    private FloatBarHooks() {
    }

    static boolean floatBarHideOn(Context ctx) {
        if (ctx == null) return false;
        try {
            return Settings.Global.getFloat(ctx.getContentResolver(), KEY_FLOATBAR_HIDE, 1f) > 0.5f;
        } catch (Throwable t) {
            return false;
        }
    }

    static void hookSmartSidebar(XC_LoadPackage.LoadPackageParam lpp) {
        try {
            Class<?> cls = XposedHelpers.findClass(FLOAT_BAR_MAIN_VIEW, lpp.classLoader);
            int count = 0;
            StringBuilder names = new StringBuilder();

            for (Method m : cls.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers())) continue;
                if (m.getReturnType() != void.class) continue;
                if (!"updateFloatBarVisibility".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                int showIndex = findFirstBooleanIndex(pt);
                if (showIndex < 0) continue;
                XposedBridge.hookMethod(m, makeHook(showIndex));
                if (count > 0) names.append(',');
                names.append(m.getName());
                count++;
            }

            if (count == 0) {
                for (Method m : cls.getDeclaredMethods()) {
                    if (Modifier.isStatic(m.getModifiers())) continue;
                    if (m.getReturnType() != void.class) continue;
                    Class<?>[] pt = m.getParameterTypes();
                    int showIndex = matchObfuscatedShowIndex(pt);
                    if (showIndex < 0) continue;
                    XposedBridge.hookMethod(m, makeHook(showIndex));
                    if (count > 0) names.append(',');
                    names.append(m.getName());
                    count++;
                }
            }

            XposedBridge.log(MainHook.TAG + ": floatbar-hook n=" + count
                    + (names.length() > 0 ? " " + names : ""));
        } catch (Throwable t) {
            XposedBridge.log(MainHook.TAG + ": floatbar-hook fail " + t);
        }
    }

    private static int findFirstBooleanIndex(Class<?>[] pt) {
        for (int i = 0; i < pt.length; i++) {
            if (pt[i] == boolean.class) return i;
        }
        return -1;
    }

    private static int matchObfuscatedShowIndex(Class<?>[] pt) {
        if (pt.length != 4) return -1;
        if (pt[0] == int.class && pt[1] == boolean.class
                && pt[2] == boolean.class && pt[3] == boolean.class) {
            return 1;
        }
        if (pt[0] == boolean.class && pt[1] == boolean.class
                && pt[2] == boolean.class && pt[3] == int.class) {
            return 0;
        }
        return -1;
    }

    private static XC_MethodHook makeHook(final int showIndex) {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    Object[] args = param.args;
                    if (args == null || args.length <= showIndex) return;
                    if (!Boolean.TRUE.equals(args[showIndex])) return;
                    if (!(param.thisObject instanceof View)) return;
                    Context ctx = ((View) param.thisObject).getContext();
                    if (!floatBarHideOn(ctx)) return;
                    args[showIndex] = Boolean.FALSE;
                    if (!sLoggedHidden) {
                        sLoggedHidden = true;
                        XposedBridge.log(MainHook.TAG + ": floatbar hidden");
                    }
                } catch (Throwable ignored) {
                }
            }
        };
    }
}
