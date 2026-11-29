package com.whoiswei.bushinailong.hook;

import android.view.SurfaceControl;
import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Track effects by their requesting window, never by a shared display/root task. */
final class CaptureDecorations {
    private static final Map<SurfaceControl, Effect> EFFECTS = new WeakHashMap<>();

    private static final class Effect {
        final WeakReference<Object> owner;
        Effect(Object owner) { this.owner = new WeakReference<>(owner); }
    }

    private CaptureDecorations() {}

    static void install(ClassLoader loader) {
        HookTools.methods("com.android.server.wm.Dimmer", loader, "adjustAppearance", chain -> {
            Object result = chain.proceed();
            try { if (!chain.getArgs().isEmpty()) trackDim(chain.getThisObject(), chain.getArg(0)); }
            catch (Throwable error) { HookTools.logOnce("track dim appearance", error); }
            return result;
        });
        for (String method : new String[]{"dimAbove", "dimBelow"}) {
            HookTools.methods("com.android.server.wm.Dimmer", loader, method, chain -> {
                Object result = chain.proceed();
                try { if (chain.getArgs().size() > 1) trackDim(chain.getThisObject(), chain.getArg(1)); }
                catch (Throwable error) { HookTools.logOnce("track Android 12 dim", error); }
                return result;
            });
        }
        HookTools.methods("com.android.server.wm.WindowContainer", loader, "onAnimationLeashCreated", chain -> {
            Object result = chain.proceed();
            try {
                for (Object arg : chain.getArgs()) if (arg instanceof SurfaceControl surface && ownContainer(chain.getThisObject())) {
                    track(surface, chain.getThisObject());
                }
            } catch (Throwable error) { HookTools.logOnce("track animation decoration", error); }
            return result;
        });
    }

    private static void trackDim(Object dimmer, Object owner) {
        Object state = HookTools.field(dimmer, "mDimState");
        Object value = HookTools.field(state, "mDimSurface");
        if (value instanceof SurfaceControl surface) track(surface, owner);
    }

    private static void track(SurfaceControl surface, Object owner) {
        if (owner == null || !surface.isValid()) return;
        synchronized (EFFECTS) {
            Effect effect = EFFECTS.get(surface);
            if (effect == null || effect.owner.get() != owner) {
                effect = new Effect(owner);
                EFFECTS.put(surface, effect);
            }
        }
    }

    private static boolean ownContainer(Object container) {
        String name = container.getClass().getSimpleName();
        if (name.equals("WindowState") || name.equals("ActivityRecord")) return true;
        if (name.equals("Task")) {
            try { return Boolean.TRUE.equals(Reflect.callMethod(container, "isLeafTask")); }
            catch (Throwable ignored) { return false; }
        }
        return false;
    }

    static void refresh() {
        Object wm = SystemPrivacy.service();
        Object lock = HookTools.field(wm, "mGlobalLock");
        if (lock == null) return;
        synchronized (lock) {
            synchronized (EFFECTS) {
                Iterator<Map.Entry<SurfaceControl, Effect>> iterator = EFFECTS.entrySet().iterator();
                while (iterator.hasNext()) {
                    Map.Entry<SurfaceControl, Effect> entry = iterator.next();
                    if (!entry.getKey().isValid() || entry.getValue().owner.get() == null) iterator.remove();
                }
            }
        }
    }

    static void collect(Object win, List<SurfaceControl> result) {
        // These containers belong to this window/task. Do not walk to DisplayArea ancestors.
        Object[] containers = {win, HookTools.field(win, "mActivityRecord"), SystemPrivacy.task(win)};
        for (Object container : containers) {
            SystemPrivacy.add(result, HookTools.field(container, "mAnimationLeash"));
            Object animator = HookTools.field(container, "mSurfaceAnimator");
            SystemPrivacy.add(result, HookTools.field(animator, "mLeash"));
            Object freezer = HookTools.field(container, "mSurfaceFreezer");
            SystemPrivacy.add(result, HookTools.field(freezer, "mLeash"));
            SystemPrivacy.add(result, HookTools.field(HookTools.field(freezer, "mSnapshot"), "mSurfaceControl"));
            // The requesting window, not the host, decides which app owns a shared dim.
            Object state = HookTools.field(HookTools.field(container, "mDimmer"), "mDimState");
            Object dimOwner = HookTools.field(state, "mLastDimmingWindow");
            if (dimOwner != null && SystemPrivacy.protectedWindow(dimOwner)) {
                SystemPrivacy.add(result, HookTools.field(state, "mDimSurface"));
            }
        }
    }

    static void copyProtected(Map<Long, SurfaceControl> copies) {
        Object lock = HookTools.field(SystemPrivacy.service(), "mGlobalLock");
        if (lock == null) return;
        synchronized (lock) {
            synchronized (EFFECTS) {
                for (Map.Entry<SurfaceControl, Effect> entry : EFFECTS.entrySet()) {
                    Object owner = entry.getValue().owner.get();
                    if (owner != null && SystemPrivacy.protectedContainer(owner)) {
                        SystemPrivacy.copyLayer(copies, entry.getKey());
                    }
                }
            }
        }
    }
}
