package com.panl.hook.backstyle;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.provider.Settings;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;

import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Tablet-compatible native AOSP BackPanel / BackPanelController capsule rendering
 * and Smart Sidebar long-swipe bridge.
 */
final class NativeBackHooks {
    private static final String BACK_PANEL_CONTROLLER =
            "com.android.systemui.navigationbar.gestural.BackPanelController";
    private static final String BACK_PANEL =
            "com.android.systemui.navigationbar.gestural.BackPanel";
    private static final String SESSION_KEY = "backstyle.native.session";
    private static final String SNAPSHOT_KEY = "backstyle.native.snapshot";
    private static final String SIDEBAR_DESCRIPTOR =
            "com.oplus.smartsidebar.aidl.ISideBarUiServiceHandler";
    private static final int TRANSACTION_TO_SHOW_SIDE_BAR = 2;

    private static volatile boolean sLoggedFailure;
    private static volatile boolean sLoggedSeen;

    private NativeBackHooks() {
    }

    static void logFailure() {
        if (!sLoggedFailure) {
            sLoggedFailure = true;
            XposedBridge.log(MainHook.TAG
                    + ": native backend unavailable; retaining stock rendering (once)");
        }
    }

    static void install(ClassLoader cl) {
        try {
            Class<?> controllerCls = XposedHelpers.findClass(BACK_PANEL_CONTROLLER, cl);
            hookRequired(controllerCls, "onMotionEvent", new ControllerHook(0));
            hookRequired(controllerCls, "updateArrowState", new ControllerHook(1));
            hookRequired(controllerCls, "onDestroy", new ControllerHook(2));
            hookRequired(controllerCls, "onViewDetached", new ControllerHook(2));

            Class<?> panelCls = XposedHelpers.findClass(BACK_PANEL, cl);
            hookRequired(panelCls, "onDraw", new PanelDrawHook());
        } catch (Throwable t) {
            logFailure();
        }
    }

    private static void hookRequired(Class<?> cls, String name, XC_MethodHook hook) {
        Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(cls, name, hook);
        if (hooks == null || hooks.isEmpty()) {
            throw new IllegalStateException(name);
        }
    }

    // ======================= BackPanel rendering =======================

    private static final class PanelDrawHook extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            nativeBeforeDraw(param);
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            nativeAfterDraw(param);
        }
    }

    private static float nativePos(Object panel, String fieldName) {
        Object anim = XposedHelpers.getObjectField(panel, fieldName);
        return XposedHelpers.getFloatField(anim, "pos");
    }

    private static void nativeSet(Object panel, String fieldName, float value) {
        Object anim = XposedHelpers.getObjectField(panel, fieldName);
        XposedHelpers.setFloatField(anim, "pos", value);
    }

    private static void nativeRestore(Object panel, String fieldName, float value) {
        try {
            nativeSet(panel, fieldName, value);
        } catch (Throwable t) {
            logFailure();
        }
    }

    private static synchronized void nativeBeforeDraw(XC_MethodHook.MethodHookParam param) {
        try {
            View v = (View) param.thisObject;
            MainHook.refreshConfigForNative(v);

            float[] snapshot = new float[]{
                    nativePos(v, "backgroundWidth"),
                    nativePos(v, "backgroundHeight"),
                    nativePos(v, "backgroundEdgeCornerRadius"),
                    nativePos(v, "backgroundFarCornerRadius"),
                    nativePos(v, "horizontalTranslation"),
                    nativePos(v, "backgroundAlpha")
            };
            param.setObjectExtra(SNAPSHOT_KEY, snapshot);

            float density = v.getResources().getDisplayMetrics().density;
            float scale = MainHook.getScale();
            float h = 32f * density * scale * (MainHook.getPillH() / MainHook.PILL_H);
            if (snapshot[0] > 0f) {
                float w = snapshot[0] * (MainHook.getWidthRatio() / MainHook.PILL_W) * scale;
                nativeSet(v, "backgroundWidth", w);
                nativeSet(v, "backgroundHeight", h);
                float r = h / 2f;
                nativeSet(v, "backgroundEdgeCornerRadius", r);
                nativeSet(v, "backgroundFarCornerRadius", r);
                nativeSet(v, "horizontalTranslation", snapshot[4] + MainHook.getInsetDp() * density);
                nativeSet(v, "backgroundAlpha", snapshot[5] * MainHook.getAlpha());
            }
        } catch (Throwable t) {
            nativeAfterDraw(param);
            logFailure();
        }
    }

    private static synchronized void nativeAfterDraw(XC_MethodHook.MethodHookParam param) {
        try {
            Object raw = param.getObjectExtra(SNAPSHOT_KEY);
            if (!(raw instanceof float[])) return;
            param.setObjectExtra(SNAPSHOT_KEY, null);
            float[] snapshot = (float[]) raw;
            Object panel = param.thisObject;
            nativeRestore(panel, "backgroundWidth", snapshot[0]);
            nativeRestore(panel, "backgroundHeight", snapshot[1]);
            nativeRestore(panel, "backgroundEdgeCornerRadius", snapshot[2]);
            nativeRestore(panel, "backgroundFarCornerRadius", snapshot[3]);
            nativeRestore(panel, "horizontalTranslation", snapshot[4]);
            nativeRestore(panel, "backgroundAlpha", snapshot[5]);
        } catch (Throwable t) {
            logFailure();
        }
    }

    // ======================= BackPanelController session =======================

    private static final class ControllerHook extends XC_MethodHook {
        private final int mode;

        ControllerHook(int mode) {
            this.mode = mode;
        }

        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            if (mode != 0) return;
            try {
                MotionEvent ev = (MotionEvent) param.args[0];
                int action = ev.getActionMasked();
                Object raw = XposedHelpers.getAdditionalInstanceField(param.thisObject, SESSION_KEY);
                if (!(raw instanceof NativeBackGesture)) return;
                NativeBackGesture session = (NativeBackGesture) raw;
                if (action == MotionEvent.ACTION_DOWN) {
                    session.cancel();
                    return;
                }
                if (session.owned) {
                    param.setResult(null);
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    session.cancel();
                }
            } catch (Throwable t) {
                logFailure();
            }
        }

        @Override
        protected void afterHookedMethod(MethodHookParam param) {
            try {
                if (param.hasThrowable()) return;
                if (!sLoggedSeen) {
                    sLoggedSeen = true;
                    XposedBridge.log(MainHook.TAG + ": native controller callback observed");
                }
                Object controller = param.thisObject;
                Object raw = XposedHelpers.getAdditionalInstanceField(controller, SESSION_KEY);
                NativeBackGesture session = raw instanceof NativeBackGesture ? (NativeBackGesture) raw : null;
                if (session == null) {
                    session = new NativeBackGesture(controller);
                    XposedHelpers.setAdditionalInstanceField(controller, SESSION_KEY, session);
                }
                if (mode == 2) {
                    session.dispose();
                    return;
                }
                if (mode == 0) {
                    MotionEvent ev = (MotionEvent) param.args[0];
                    int action = ev.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        session.down = true;
                        session.attempted = false;
                        session.prepare();
                    } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        session.cancel();
                    }
                }
                session.sync();
            } catch (Throwable t) {
                logFailure();
            }
        }
    }

    private static long nativeDelay(View view) {
        if (view == null) return -1L;
        Display d = view.getDisplay();
        if (d == null || d.getDisplayId() != Display.DEFAULT_DISPLAY) return -1L;
        MainHook.refreshConfigForNative(view);
        if (!MainHook.isSidebarEnabled()) return -1L;
        long holdMs = MainHook.getSidebarHoldMs();
        if (holdMs <= 0L) return -1L;
        try {
            ContentResolver cr = view.getContext().getContentResolver();
            if (Settings.Secure.getInt(cr, "edge_panel_toggle", 0) == 0) return -1L;
        } catch (Throwable t) {
            return -1L;
        }
        return holdMs;
    }

    private static boolean nativeShow(View view, NativeSidebarBridge bridge) {
        if (nativeDelay(view) < 0L) return false;
        if (!view.isAttachedToWindow()) return false;
        return bridge != null && bridge.show(view);
    }

    private static final class NativeBackGesture implements Runnable {
        private final Object controller;
        private final View view;
        boolean down;
        boolean attempted;
        private boolean armed;
        boolean owned;
        private boolean sidePrepared;
        private NativeSidebarBridge bridge;

        NativeBackGesture(Object controller) {
            this.controller = controller;
            this.view = (View) XposedHelpers.getObjectField(controller, "mView");
        }

        void cancel() {
            down = false;
            owned = false;
            disarm();
            if (bridge != null && !bridge.ready()) {
                bridge.close();
                bridge = null;
            }
        }

        void prepare() {
            sidePrepared = false;
            if (nativeDelay(view) < 0L) return;
            if (bridge != null) {
                if (bridge.ready()) return;
                bridge.close();
            }
            bridge = new NativeSidebarBridge(view);
        }

        void dispose() {
            cancel();
            if (bridge != null) {
                bridge.close();
                bridge = null;
            }
        }

        private void disarm() {
            view.removeCallbacks(this);
            armed = false;
        }

        private boolean active() {
            if (!down || attempted) return false;
            Object state = XposedHelpers.getObjectField(controller, "currentState");
            return state instanceof Enum && "ACTIVE".equals(((Enum<?>) state).name());
        }

        void sync() {
            if (!active()) {
                disarm();
                return;
            }
            if (armed || !view.isAttachedToWindow()) return;
            long delay = nativeDelay(view);
            if (delay < 0L) return;
            if (!sidePrepared) {
                if (!NativeSidebarBridge.prepareSide(view)) return;
                sidePrepared = true;
            }
            armed = view.postDelayed(this, delay);
        }

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public void run() {
            try {
                if (!armed) return;
                disarm();
                if (!active()) return;
                if (nativeDelay(view) < 0L || !view.isAttachedToWindow()) return;
                attempted = true;
                if (!nativeShow(view, bridge)) return;
                Object curState = XposedHelpers.getObjectField(controller, "currentState");
                Class<? extends Enum> enumCls = (Class<? extends Enum>) curState.getClass();
                Enum<?> cancelled = Enum.valueOf(enumCls, "CANCELLED");
                XposedHelpers.callMethod(controller, "updateArrowState", cancelled, Boolean.TRUE);
                owned = true;
            } catch (Throwable t) {
                cancel();
                logFailure();
            }
        }
    }

    private static final class NativeSidebarBridge implements ServiceConnection {
        private Context context;
        private IBinder binder;
        private boolean bound;
        private boolean closed;

        NativeSidebarBridge(View view) {
            try {
                Context ctx = view.getContext();
                Context app = ctx.getApplicationContext();
                if (app != null) ctx = app;
                this.context = ctx;
                Intent intent = new Intent(MainHook.SIDEBAR_ACTION);
                intent.setPackage(MainHook.SIDEBAR_PKG);
                this.bound = ctx.bindService(intent, this, Context.BIND_AUTO_CREATE);
            } catch (Throwable t) {
                logFailure();
            }
        }

        void close() {
            closed = true;
            binder = null;
            if (bound) {
                bound = false;
                try {
                    context.unbindService(this);
                } catch (Throwable t) {
                    logFailure();
                }
            }
        }

        boolean ready() {
            return !closed && binder != null && binder.isBinderAlive();
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            if (!closed) {
                binder = service;
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            binder = null;
        }

        @Override
        public void onBindingDied(ComponentName name) {
            close();
        }

        @Override
        public void onNullBinding(ComponentName name) {
            close();
        }

        static boolean prepareSide(View view) {
            boolean isLeft = XposedHelpers.getBooleanField(view, "isLeftPanel");
            int target = isLeft ? 1 : 0;
            ContentResolver cr = view.getContext().getContentResolver();
            int cur = Settings.Secure.getInt(cr, MainHook.KEY_SIDEBAR_LEFT, -1);
            if (target != cur) {
                return Settings.Secure.putInt(cr, MainHook.KEY_SIDEBAR_LEFT, target);
            }
            return true;
        }

        boolean show(View view) {
            if (!ready()) return false;
            Parcel data = null;
            Parcel reply = null;
            try {
                Bundle b = buildBundle(view);
                data = Parcel.obtain();
                reply = Parcel.obtain();
                data.writeInterfaceToken(SIDEBAR_DESCRIPTOR);
                data.writeTypedObject(b, 0);
                IBinder bnd = binder;
                if (bnd == null || !bnd.isBinderAlive()) return false;
                boolean ok = bnd.transact(TRANSACTION_TO_SHOW_SIDE_BAR, data, reply, 0);
                if (!ok) return false;
                reply.readException();
                return true;
            } catch (Throwable t) {
                logFailure();
                return false;
            } finally {
                if (data != null) data.recycle();
                if (reply != null) reply.recycle();
            }
        }

        private static Bundle buildBundle(View view) {
            Matrix m = new Matrix();
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            m.preTranslate(loc[0], loc[1]);
            boolean isLeft = XposedHelpers.getBooleanField(view, "isLeftPanel");
            if (!isLeft) {
                m.preTranslate(view.getWidth(), 0f);
                m.preScale(-1f, 1f);
            }
            float tx = nativePos(view, "horizontalTranslation");
            float ty = nativePos(view, "verticalTranslation") + view.getHeight() / 2f;
            m.preTranslate(tx, ty);
            float scale = nativePos(view, "scale");
            float pivotX = nativePos(view, "scalePivotX");
            m.preScale(scale, scale, pivotX, 0f);

            float bw = nativePos(view, "backgroundWidth");
            float bh = nativePos(view, "backgroundHeight");
            float halfH = bh / 2f;
            RectF rf = new RectF(0f, -halfH, bw, halfH);
            m.mapRect(rf);
            Rect rect = new Rect();
            rf.roundOut(rect);

            Bundle b = new Bundle();
            b.putParcelable("showRect", rect);
            b.putBoolean("showState", true);
            b.putFloat("cornerRadius", nativePos(view, "backgroundEdgeCornerRadius"));
            b.putInt("backgroundColor", MainHook.BG_COLOR);
            return b;
        }
    }
}
