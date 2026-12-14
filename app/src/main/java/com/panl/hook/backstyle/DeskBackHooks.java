package com.panl.hook.backstyle;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Desktop back-gesture hooks for ColorOS Launcher and SystemUI.
 */
final class DeskBackHooks {
    private static final String KEY_DESK_BACK = "backstyle_desk_back";
    private static final String OPLUS_WAM = "com.oplus.view.OplusWindowAttributesManager";
    private static final String DISPLAY_BACK_IMPL =
            "com.android.systemui.navigationbar.gestural.DisplayBackGestureHandlerImpl";
    private static final String SIDE_DETECTOR =
            "com.oplus.systemui.navigationbar.gesture.sidegesture.SideGestureDetector";

    private static final int LOG_EXCL = 1 << 0;
    private static final int LOG_VR = 1 << 1;
    private static final int LOG_TOUCH = 1 << 2;
    private static final int LOG_GESTURE = 1 << 3;
    private static final int LOG_EXCL_FLAG = 1 << 4;
    private static final int LOG_RESTRICTION = 1 << 5;
    private static final int LOG_EXCL_REGION = 1 << 6;
    private static final int LOG_GE_RESET = 1 << 7;
    private static final int LOG_ALLOWED = 1 << 8;

    private static volatile boolean sDesk = true;
    private static int sLogMask;

    private static WeakReference<View> sTouchRoot;
    private static WeakReference<View> sRootView;
    private static WeakReference<Object> sViewRoot;
    private static long sClearAt;

    private static boolean sSwipeActive;
    private static float sDownX;
    private static float sDownY;
    private static float sDx;
    private static float sDy;

    private DeskBackHooks() {
    }

    static boolean deskBackOn(Context ctx) {
        if (ctx == null) return false;
        try {
            return Settings.Global.getFloat(ctx.getContentResolver(), KEY_DESK_BACK, 1f) > 0.5f;
        } catch (Throwable t) {
            return false;
        }
    }

    static void refreshFromContext(Context ctx) {
        if (ctx != null) {
            sDesk = deskBackOn(ctx);
        }
    }

    private static boolean gestureNavOn(Context ctx) {
        if (ctx == null) return false;
        try {
            return Settings.Secure.getInt(ctx.getContentResolver(), "navigation_mode", 0) == 2;
        } catch (Throwable t) {
            return false;
        }
    }

    private static synchronized void logOnce(int bit, String msg) {
        if ((sLogMask & bit) != 0) return;
        sLogMask |= bit;
        XposedBridge.log(msg);
    }

    private static Context currentAppContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method m = at.getMethod("currentApplication");
            Object app = m.invoke(null);
            if (app instanceof Application) {
                return (Context) app;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Context extractContext(Object obj) {
        if (obj == null) return null;
        if (obj instanceof View) {
            return ((View) obj).getContext();
        }
        if (obj instanceof Window) {
            return ((Window) obj).getContext();
        }
        if (obj instanceof Context) {
            return (Context) obj;
        }
        try {
            Object ctx = XposedHelpers.getObjectField(obj, "mContext");
            if (ctx instanceof Context) return (Context) ctx;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Activity unwrapActivity(Context ctx) {
        int depth = 0;
        Context cur = ctx;
        while (cur != null && depth < 8) {
            if (cur instanceof Activity) return (Activity) cur;
            if (cur instanceof ContextWrapper) {
                cur = ((ContextWrapper) cur).getBaseContext();
            } else {
                break;
            }
            depth++;
        }
        return null;
    }

    private static int hookAllNames(String className, String methodName,
                                    XC_MethodHook hook, ClassLoader cl) {
        try {
            Class<?> c = XposedHelpers.findClass(className, cl);
            Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(c, methodName, hook);
            return hooks == null ? 0 : hooks.size();
        } catch (Throwable t) {
            return 0;
        }
    }

    // ======================= Launcher 侧 =======================

    static void hookLauncher(XC_LoadPackage.LoadPackageParam lpp) {
        ClassLoader cl = lpp.classLoader;

        XC_MethodHook exclRectHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    Context ctx = extractContext(param.thisObject);
                    boolean enabled = deskBackOn(ctx);
                    sDesk = enabled;
                    if (param.thisObject != null) {
                        logOnce(LOG_EXCL_FLAG, MainHook.TAG + ": excl-flag=" + enabled
                                + " cls=" + param.thisObject.getClass().getName());
                    }
                    if (!enabled || param.args == null) return;
                    for (int i = 0; i < param.args.length; i++) {
                        Object arg = param.args[i];
                        if (arg instanceof List<?>) {
                            if (!((List<?>) arg).isEmpty()) {
                                logOnce(LOG_EXCL, MainHook.TAG + ": excl-clear");
                            }
                            param.args[i] = new ArrayList<Rect>();
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        };

        int nView = hookAllNames("android.view.View", "setSystemGestureExclusionRects", exclRectHook, cl);
        XposedBridge.log(MainHook.TAG + ": rect-hook android.view.View#setSystemGestureExclusionRects n=" + nView);
        int nWin = hookAllNames("android.view.Window", "setSystemGestureExclusionRects", exclRectHook, cl);
        XposedBridge.log(MainHook.TAG + ": rect-hook android.view.Window#setSystemGestureExclusionRects n=" + nWin);

        int nRestr = hookAllNames(OPLUS_WAM, "setBackGestureRestriction", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    Object[] args = param.args;
                    if (args == null || args.length < 2) return;
                    if (!(args[0] instanceof Window) || !(args[1] instanceof Integer)) return;
                    Context ctx = ((Window) args[0]).getContext();
                    if (!deskBackOn(ctx)) return;
                    int flags = (Integer) args[1];
                    if ((flags & 1) == 0) return;
                    args[1] = flags & ~1;
                    logOnce(LOG_RESTRICTION, MainHook.TAG + ": back-restriction cleared");
                } catch (Throwable ignored) {
                }
            }
        }, cl);
        XposedBridge.log(MainHook.TAG + ": restriction-hook n=" + nRestr);

        int nSetView = hookAllNames("android.view.ViewRootImpl", "setView", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof View) {
                        installTouchListener((View) param.args[0]);
                    }
                    setViewRoot(param.thisObject);
                } catch (Throwable ignored) {
                }
            }
        }, cl);

        int nResume = hookAllNames("android.app.Activity", "onResume", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (!(param.thisObject instanceof Activity)) return;
                    Window w = ((Activity) param.thisObject).getWindow();
                    if (w == null) return;
                    final View decor = w.getDecorView();
                    if (decor == null) return;
                    installTouchListener(decor);
                    decor.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            clearIfNeeded();
                        }
                    }, 1000L);
                } catch (Throwable ignored) {
                }
            }
        }, cl);

        XC_MethodHook gestureHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    if (param.args == null || param.args.length == 0) return;
                    if (!(param.args[0] instanceof MotionEvent)) return;
                    MotionEvent ev = (MotionEvent) param.args[0];

                    Activity act = null;
                    Context ctx = null;
                    if (param.thisObject instanceof Activity) {
                        act = (Activity) param.thisObject;
                        ctx = act;
                    } else {
                        ctx = extractContext(param.thisObject);
                        if (ctx == null && param.thisObject != null) {
                            try {
                                Object mView = XposedHelpers.getObjectField(param.thisObject, "mView");
                                if (mView instanceof View) {
                                    ctx = ((View) mView).getContext();
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                        if (ctx != null) act = unwrapActivity(ctx);
                    }
                    if (ctx == null) return;
                    handleLauncherMotion(ctx, act, ev);
                } catch (Throwable ignored) {
                }
            }
        };

        int nDisp = hookAllNames("android.view.ViewRootImpl", "dispatchInputEvent", gestureHook, cl);
        int nActDisp = hookAllNames("android.app.Activity", "dispatchTouchEvent", gestureHook, cl);
        XposedBridge.log(MainHook.TAG + ": launcher-gesture hooks setView=" + nSetView
                + " resume=" + nResume + " vrDisp=" + nDisp + " actDisp=" + nActDisp);
    }

    private static void installTouchListener(View decor) {
        if (decor == null) return;
        View prev = sTouchRoot == null ? null : sTouchRoot.get();
        if (prev == decor) return;
        sTouchRoot = new WeakReference<>(decor);
        decor.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (v != null && event != null) {
                    Context ctx = v.getContext();
                    handleLauncherMotion(ctx, unwrapActivity(ctx), event);
                }
                return false;
            }
        });
        setRootAndVr(decor);
        clearExcl(decor);
        logOnce(LOG_TOUCH, MainHook.TAG + ": touch-listener installed");
    }

    private static void setViewRoot(Object vr) {
        if (vr == null) return;
        sViewRoot = new WeakReference<>(vr);
        forceWmClear();
    }

    private static void setRootAndVr(View root) {
        if (root == null) return;
        sRootView = new WeakReference<>(root);
        if (sViewRoot == null || sViewRoot.get() == null) {
            try {
                Object attachInfo = XposedHelpers.getObjectField(root, "mAttachInfo");
                if (attachInfo != null) {
                    Object vr = XposedHelpers.getObjectField(attachInfo, "mViewRootImpl");
                    if (vr != null) {
                        sViewRoot = new WeakReference<>(vr);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        forceWmClear();
    }

    private static void forceWmClear() {
        try {
            Object vr = sViewRoot == null ? null : sViewRoot.get();
            if (vr == null) return;
            Context ctx = extractContext(vr);
            if (!deskBackOn(ctx)) return;
            Object mView = XposedHelpers.getObjectField(vr, "mView");
            if (!(mView instanceof View)) return;
            ((View) mView).setSystemGestureExclusionRects(new ArrayList<Rect>());
            logOnce(LOG_VR, MainHook.TAG + ": vr-view cleared");
        } catch (Throwable ignored) {
        }
    }

    private static void clearIfNeeded() {
        try {
            View root = sRootView == null ? null : sRootView.get();
            if (sViewRoot != null && sViewRoot.get() != null && root != null) {
                setRootAndVr(root);
            } else {
                forceWmClear();
            }
            if (root == null) return;
            long now = SystemClock.uptimeMillis();
            if (now - sClearAt < 500L) return;
            sClearAt = now;
            clearExcl(root);
        } catch (Throwable ignored) {
        }
    }

    private static void clearExcl(View root) {
        if (root == null || !deskBackOn(root.getContext())) return;
        clearExclInner(root);
    }

    private static void clearExclInner(View v) {
        if (v == null) return;
        try {
            List<Rect> rects = v.getSystemGestureExclusionRects();
            if (rects != null && !rects.isEmpty()) {
                v.setSystemGestureExclusionRects(new ArrayList<Rect>());
            }
            if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                int n = vg.getChildCount();
                for (int i = 0; i < n; i++) {
                    clearExclInner(vg.getChildAt(i));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void handleLauncherMotion(Context ctx, Activity act, MotionEvent ev) {
        if (ctx == null || ev == null) return;
        boolean enabled = deskBackOn(ctx);
        logOnce(LOG_GESTURE, MainHook.TAG + ": gtouch desk=" + enabled + " act=" + ev.getActionMasked());
        if (!enabled) {
            sSwipeActive = false;
            return;
        }
        clearIfNeeded();
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            float rx = ev.getRawX();
            float ry = ev.getRawY();
            int width = ctx.getResources().getDisplayMetrics().widthPixels;
            if (rx < 120f || rx > width - 120f) {
                sSwipeActive = true;
                sDownX = rx;
                sDownY = ry;
                sDx = 0f;
                sDy = 0f;
            } else {
                sSwipeActive = false;
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (sSwipeActive) {
                sDx = ev.getRawX() - sDownX;
                sDy = ev.getRawY() - sDownY;
            }
        } else if (action == MotionEvent.ACTION_UP) {
            if (sSwipeActive && Math.abs(sDx) >= 120f && Math.abs(sDy) <= 300f) {
                sSwipeActive = false;
                if (act != null) {
                    XposedBridge.log(MainHook.TAG + ": desktop-back fired");
                    act.onBackPressed();
                }
            } else {
                sSwipeActive = false;
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            sSwipeActive = false;
        }
    }

    // ======================= SystemUI 侧 =======================

    static void hookSystemUi(XC_LoadPackage.LoadPackageParam lpp) {
        ClassLoader cl = lpp.classLoader;

        int a = hookAllNames(DISPLAY_BACK_IMPL, "getExcludeRegion", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!sDesk) return;
                param.setResult(new Region());
                logOnce(LOG_EXCL_REGION, MainHook.TAG + ": excl-region cleared");
            }
        }, cl);

        int b = hookAllNames(DISPLAY_BACK_IMPL, "onMotionEvent", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!sDesk) return;
                try {
                    XposedHelpers.setObjectField(param.thisObject, "excludeRegion", new Region());
                    logOnce(LOG_GE_RESET, MainHook.TAG + ": ge-exclude reset");
                } catch (Throwable ignored) {
                }
            }
        }, cl);

        int c = hookAllNames(SIDE_DETECTOR, "setIsBackGestureAllowed", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    Context ctx = extractContext(param.thisObject);
                    if (!deskBackOn(ctx) || !gestureNavOn(ctx)) return;
                    if (param.args != null && param.args.length > 0) {
                        param.args[0] = Boolean.TRUE;
                        logOnce(LOG_ALLOWED, MainHook.TAG + ": back-allowed forced");
                    }
                } catch (Throwable ignored) {
                }
            }
        }, cl);

        int d = 0;
        XC_MethodHook exclChangedHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                filterSystemUiExclusion(param);
            }
        };
        for (int i = 1; i <= 16; i++) {
            d += hookAllNames(SIDE_DETECTOR + "$" + i, "onSystemGestureExclusionChanged", exclChangedHook, cl);
        }

        XposedBridge.log(MainHook.TAG + ": exclregion a=" + a + " b=" + b + " c=" + c + " d=" + d);
    }

    private static void filterSystemUiExclusion(XC_MethodHook.MethodHookParam param) {
        try {
            if (!sDesk) {
                Context app = currentAppContext();
                if (!deskBackOn(app)) return;
                sDesk = true;
            }
            Object[] args = param.args;
            if (args == null || args.length < 3) return;
            if (!(args[1] instanceof Region)) return;
            Region region = (Region) args[1];
            if (region.isEmpty()) return;

            Rect bounds = region.getBounds();
            DisplayMetrics dm = Resources.getSystem().getDisplayMetrics();
            int w = dm.widthPixels;
            int h = dm.heightPixels;
            if (w <= 0 || h <= 0) return;

            if (bounds.left <= 4 && bounds.right >= w - 4
                    && (bounds.bottom - bounds.top) * 10L >= h * 6L) {
                args[1] = new Region();
                args[2] = new Region();
                logOnce(LOG_EXCL, MainHook.TAG + ": desk-back 忽略系统手势排除区域 " + bounds);
            }
        } catch (Throwable ignored) {
        }
    }
}
