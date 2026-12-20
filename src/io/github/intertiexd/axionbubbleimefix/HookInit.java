package io.github.intertiexd.axionbubbleimefix;

import android.os.Binder;

import java.util.List;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * AxionOS Bubble IME Fix.
 *
 * AxionOS freeform calls WindowToken#positionChildAt(..., includingParents = true) from
 * Session#bringToFront / Session#bringToBack, which hoists the freeform bubble task token
 * (Leaf:3:12) above the IME placeholder token (ImePlaceholder:13:14). The IME then spawns
 * behind Android Chat Bubbles.
 *
 * This module replaces both methods and only ever reorders with includingParents = false,
 * additionally clamping the token to a layer-safe index.
 */
public final class HookInit implements IXposedHookLoadPackage {

    private static final String TAG = "[AxionBubbleImeFix]";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (lpparam == null) {
            return;
        }
        if (!"android".equals(lpparam.packageName) || !"android".equals(lpparam.processName)) {
            return;
        }

        try {
            final Class<?> sessionClass =
                    XposedHelpers.findClass("com.android.server.wm.Session", lpparam.classLoader);
            final Class<?> iWindowClass =
                    XposedHelpers.findClass("android.view.IWindow", lpparam.classLoader);

            XposedHelpers.findAndHookMethod(sessionClass, "bringToFront", iWindowClass,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            return replaceBringToFront(param);
                        }
                    });

            XposedHelpers.findAndHookMethod(sessionClass, "bringToBack", iWindowClass, iWindowClass,
                    new XC_MethodReplacement() {
                        @Override
                        protected Object replaceHookedMethod(MethodHookParam param) {
                            return replaceBringToBack(param);
                        }
                    });

            XposedBridge.log(TAG + " Hooked Session.bringToFront & bringToBack (includingParents=false)");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " init error");
            XposedBridge.log(t);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Session#bringToFront(IWindow)
    // ---------------------------------------------------------------------------------------

    private static Object replaceBringToFront(XC_MethodHook.MethodHookParam param) {
        try {
            final Object mService = XposedHelpers.getObjectField(param.thisObject, "mService");
            if (mService == null) {
                XposedBridge.log(TAG + " bringToFront: mService is null");
                return null;
            }
            final Object globalLock = XposedHelpers.getObjectField(mService, "mGlobalLock");
            if (globalLock == null) {
                XposedBridge.log(TAG + " bringToFront: mGlobalLock is null");
                return null;
            }

            synchronized (globalLock) {
                final long ident = Binder.clearCallingIdentity();
                try {
                    final Object win = XposedHelpers.callMethod(
                            mService, "windowForClient", param.thisObject, param.args[0]);
                    if (win == null) {
                        return null;
                    }

                    final Object token = XposedHelpers.getObjectField(win, "mToken");
                    if (token != null) {
                        // Move the app window to the top of its own token only.
                        XposedHelpers.callMethod(token, "positionChildAt", Integer.MAX_VALUE, win, false);

                        final Object tokenParent = XposedHelpers.callMethod(token, "getParent");
                        if (tokenParent != null) {
                            // Re-position the token among same-or-lower layers so that the
                            // ImePlaceholder token (and its layer) can never be hoisted away.
                            computeSafeTopPosition(tokenParent, token);
                        }
                    }

                    final Object dc = XposedHelpers.callMethod(win, "getDisplayContent");
                    if (dc != null) {
                        XposedHelpers.callMethod(dc, "assignWindowLayers", true);
                        XposedHelpers.callMethod(dc, "scheduleAnimation");
                    }
                    return null;
                } finally {
                    Binder.restoreCallingIdentity(ident);
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " bringToFront error");
            XposedBridge.log(t);
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------
    // Session#bringToBack(IWindow, IWindow)
    // ---------------------------------------------------------------------------------------

    private static Object replaceBringToBack(XC_MethodHook.MethodHookParam param) {
        try {
            final Object mService = XposedHelpers.getObjectField(param.thisObject, "mService");
            if (mService == null) {
                XposedBridge.log(TAG + " bringToBack: mService is null");
                return null;
            }
            final Object globalLock = XposedHelpers.getObjectField(mService, "mGlobalLock");
            if (globalLock == null) {
                XposedBridge.log(TAG + " bringToBack: mGlobalLock is null");
                return null;
            }

            synchronized (globalLock) {
                final long ident = Binder.clearCallingIdentity();
                try {
                    final Object win = XposedHelpers.callMethod(
                            mService, "windowForClient", param.thisObject, param.args[0]);
                    if (win == null) {
                        return null;
                    }

                    final Object targetWindow = (param.args != null && param.args.length > 1)
                            ? param.args[1] : null;

                    final Object parent = XposedHelpers.callMethod(win, "getParent");
                    final Object token = XposedHelpers.getObjectField(win, "mToken");

                    if (targetWindow != null) {
                        final Object targetWin = XposedHelpers.callMethod(
                                mService, "windowForClient", param.thisObject, targetWindow);
                        if (targetWin == null) {
                            return null;
                        }

                        final Object targetParent = XposedHelpers.callMethod(targetWin, "getParent");

                        if (parent != null && parent == targetParent) {
                            // Same window container: place win directly below targetWin.
                            positionBelow(parent, win, targetWin);
                        } else if (token != null) {
                            final Object targetToken = XposedHelpers.getObjectField(targetWin, "mToken");
                            final Object tokenParent = XposedHelpers.callMethod(token, "getParent");
                            if (targetToken != null && tokenParent != null
                                    && tokenParent == XposedHelpers.callMethod(targetToken, "getParent")) {
                                // Same token container: place token directly below targetToken.
                                positionBelow(tokenParent, token, targetToken);
                            }
                        }
                    } else {
                        if (parent != null) {
                            XposedHelpers.callMethod(parent, "positionChildAt", 0, win, false);
                        }
                        if (token != null) {
                            final Object tokenParent = XposedHelpers.callMethod(token, "getParent");
                            if (tokenParent != null) {
                                computeSafeBottomPosition(tokenParent, token);
                            }
                        }
                    }

                    final Object dc = XposedHelpers.callMethod(win, "getDisplayContent");
                    if (dc != null) {
                        XposedHelpers.callMethod(dc, "assignWindowLayers", true);
                        XposedHelpers.callMethod(dc, "scheduleAnimation");
                    }
                    return null;
                } finally {
                    Binder.restoreCallingIdentity(ident);
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " bringToBack error");
            XposedBridge.log(t);
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    /**
     * Computes the highest index in {@code tokenParent#mChildren} that still keeps {@code token}
     * within its own window layer (i.e. below every child of a strictly higher layer) and applies
     * it with includingParents = false.
     *
     * Falls back to moving the token to the top of its parent with includingParents = false if
     * the layer name space is unavailable or the parent holds non-WindowToken children.
     * includingParents = true is NEVER used.
     */
    private static void computeSafeTopPosition(Object tokenParent, Object token) {
        int targetPos;
        int oldIndex;
        try {
            final List<?> children = (List<?>) XposedHelpers.getObjectField(tokenParent, "mChildren");
            if (children == null) {
                XposedBridge.log(TAG + " computeSafeTopPosition: mChildren is null, using top");
                XposedHelpers.callMethod(
                        tokenParent, "positionChildAt", Integer.MAX_VALUE, token, false);
                return;
            }
            oldIndex = children.indexOf(token);
            if (oldIndex < 0) {
                return;
            }

            final int myLayer = layerOf(token);
            targetPos = 0;
            for (int i = children.size() - 1; i >= 0; i--) {
                if (i == oldIndex) {
                    continue;
                }
                final int childLayer = layerOf(children.get(i));
                if (childLayer <= myLayer) {
                    targetPos = (i > oldIndex) ? i : (i + 1);
                    break;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " computeSafeTopPosition: fallback to top (" + t + ")");
            try {
                XposedHelpers.callMethod(
                        tokenParent, "positionChildAt", Integer.MAX_VALUE, token, false);
            } catch (Throwable ignored) {
                XposedBridge.log(ignored);
            }
            return;
        }

        if (targetPos != oldIndex) {
            XposedHelpers.callMethod(tokenParent, "positionChildAt", targetPos, token, false);
        }
    }

    /**
     * Computes the lowest index in {@code tokenParent#mChildren} that still keeps {@code token}
     * within its own window layer (i.e. above every child of a strictly lower layer) and applies
     * it with includingParents = false.
     *
     * Falls back to positionChildAt(Integer.MIN_VALUE, token, false) on any failure.
     * includingParents = true is NEVER used.
     */
    private static void computeSafeBottomPosition(Object tokenParent, Object token) {
        int targetPos;
        int oldIndex;
        try {
            final List<?> children = (List<?>) XposedHelpers.getObjectField(tokenParent, "mChildren");
            if (children == null) {
                XposedBridge.log(TAG + " computeSafeBottomPosition: mChildren is null, using bottom");
                XposedHelpers.callMethod(
                        tokenParent, "positionChildAt", Integer.MIN_VALUE, token, false);
                return;
            }
            oldIndex = children.indexOf(token);
            if (oldIndex < 0) {
                return;
            }

            final int myLayer = layerOf(token);
            targetPos = children.size() - 1;
            for (int i = 0; i < children.size(); i++) {
                if (i == oldIndex) {
                    continue;
                }
                final int childLayer = layerOf(children.get(i));
                if (childLayer >= myLayer) {
                    targetPos = (i < oldIndex) ? i : (i - 1);
                    break;
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " computeSafeBottomPosition: fallback to bottom (" + t + ")");
            try {
                XposedHelpers.callMethod(
                        tokenParent, "positionChildAt", Integer.MIN_VALUE, token, false);
            } catch (Throwable ignored) {
                XposedBridge.log(ignored);
            }
            return;
        }

        if (targetPos != oldIndex) {
            XposedHelpers.callMethod(tokenParent, "positionChildAt", targetPos, token, false);
        }
    }

    /**
     * Same as {@code WindowToken#getWindowLayerFromType()} but tolerant of children that are not
     * WindowTokens: such a child throws and is treated as an "infinite" layer, which forces the
     * caller into its safe fallback path instead of reordering blindly.
     */
    private static int layerOf(Object windowToken) {
        final Integer layer = (Integer) XposedHelpers.callMethod(windowToken, "getWindowLayerFromType");
        if (layer == null) {
            throw new IllegalStateException("getWindowLayerFromType returned null");
        }
        return layer.intValue();
    }

    /**
     * Mirrors Session.java: places {@code child} directly below {@code sibling} inside
     * {@code parent#mChildren}, with includingParents = false.
     */
    private static void positionBelow(Object parent, Object child, Object sibling) {
        final List<?> children = (List<?>) XposedHelpers.getObjectField(parent, "mChildren");
        if (children == null) {
            return;
        }
        final int windowIndex = children.indexOf(child);
        final int targetIndex = children.indexOf(sibling);
        if (windowIndex < 0 || targetIndex < 0) {
            return;
        }
        final int position = (windowIndex < targetIndex) ? (targetIndex - 1) : targetIndex;
        XposedHelpers.callMethod(parent, "positionChildAt", position, child, false);
    }
}
