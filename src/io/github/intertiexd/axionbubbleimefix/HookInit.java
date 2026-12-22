package io.github.intertiexd.axionbubbleimefix;

import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * AxionOS Bubble IME Fix - v1.1.0 surgical (non-invasive) design.
 *
 * <p><b>Problem.</b> AxionOS freeform reorders window tokens from
 * {@code Session#bringToFront(IWindow)} / {@code Session#bringToBack(IWindow, IWindow)}.
 * Those methods call {@code positionChildAt(..., includingParents = true)} on the token's
 * parent chain, which can hoist the freeform bubble task token ({@code Leaf:3:12}) above the
 * IME placeholder token ({@code ImePlaceholder:13:14}). Gboard / any IME then spawns behind
 * Android Chat Bubbles until reboot.
 *
 * <p><b>Strategy.</b> Nothing is replaced. The hooks are purely observational plus
 * corrective:
 * <ol>
 *   <li>{@code Session#bringToFront} and {@code Session#bringToBack} get an
 *       {@link XC_MethodHook} that only bumps a re-entrant {@code ThreadLocal} depth counter
 *       ({@link #SESSION_REORDER_DEPTH}) before the original body and unwinds it afterwards.
 *       The original AxionOS {@code Session} code - global lock handling, Binder identity
 *       clearing, {@code windowForClient}, {@code assignWindowLayers},
 *       {@code scheduleAnimation} and every future upstream addition - therefore runs
 *       untouched.</li>
 *   <li>{@code DisplayArea#positionChildAt} and {@code WindowContainer#positionChildAt} get an
 *       {@link XC_MethodHook} that is a complete no-op unless the depth counter is non-zero
 *       (i.e. unless we are inside our own {@code Session#bringToFront/bringToBack} call on the
 *       same thread). Inside that window it (a) blocks any attempt to reposition a
 *       {@code DisplayArea} child, (b) forces {@code includingParents = false} so the
 *       {@code DisplayArea} boundary is never crossed, and (c) clamps a {@code WindowToken}
 *       move to the highest / lowest index its own window layer allows, so multi-freeform
 *       stacking inside {@code Leaf:3:12} keeps working while the token can never climb above
 *       {@code ImePlaceholder:13:14}.</li>
 * </ol>
 *
 * <p><b>Failure policy.</b> Hooks are only installed after the target method's return type has
 * been verified to be {@code void}, and the corrective reorder is only installed when the
 * position hooks are in place. Any runtime failure while clamping cancels the move
 * ({@code param.setResult(null)}) instead of letting the token jump to
 * {@code Integer.MAX_VALUE} / {@code Integer.MIN_VALUE}. Runtime error logging is
 * rate-limited ({@link #MAX_ERROR_LOGS}); initialisation logging is never suppressed.
 */
public final class HookInit implements IXposedHookLoadPackage {

    private static final String TAG = "[AxionBubbleImeFix]";
    private static final String MODULE_VERSION = "1.1.0";

    /** Maximum number of runtime error reports that are ever logged. */
    private static final int MAX_ERROR_LOGS = 5;

    /** Counts runtime error reports so logs can never flood logcat. */
    private static final AtomicInteger ERROR_LOG_COUNT = new AtomicInteger();

    /**
     * Re-entrant depth counter for "we are currently inside our own
     * {@code Session#bringToFront / Session#bringToBack} call" on the current thread.
     * {@code Binder} threads are pooled, so {@link #exitSessionReorder()} removes the entry
     * once the depth reaches zero to make sure no state is ever retained.
     */
    private static final ThreadLocal<Integer> SESSION_REORDER_DEPTH = new ThreadLocal<>();

    private static final String SESSION_CLASS = "com.android.server.wm.Session";
    private static final String IWINDOW_CLASS = "android.view.IWindow";
    private static final String WINDOW_CONTAINER_CLASS = "com.android.server.wm.WindowContainer";
    private static final String DISPLAY_AREA_CLASS = "com.android.server.wm.DisplayArea";
    private static final String WINDOW_TOKEN_CLASS = "com.android.server.wm.WindowToken";

    /** {@code com.android.server.wm.DisplayArea}, resolved once per process. */
    private volatile Class<?> displayAreaClass;

    /** {@code com.android.server.wm.WindowToken}, resolved once per process. */
    private volatile Class<?> windowTokenClass;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (lpparam == null) {
            return;
        }
        if (!"android".equals(lpparam.packageName) || !"android".equals(lpparam.processName)) {
            return;
        }

        try {
            final ClassLoader classLoader = lpparam.classLoader;

            final Class<?> sessionClass = resolveClass(SESSION_CLASS, classLoader);
            final Class<?> iWindowClass = resolveClass(IWINDOW_CLASS, classLoader);
            final Class<?> windowContainerClass = resolveClass(WINDOW_CONTAINER_CLASS, classLoader);
            final Class<?> resolvedDisplayAreaClass = resolveClass(DISPLAY_AREA_CLASS, classLoader);
            final Class<?> resolvedWindowTokenClass = resolveClass(WINDOW_TOKEN_CLASS, classLoader);

            if (windowContainerClass == null || resolvedDisplayAreaClass == null
                    || resolvedWindowTokenClass == null) {
                logInit("required WindowManager classes missing, refusing to hook (no-op)");
                return;
            }
            this.displayAreaClass = resolvedDisplayAreaClass;
            this.windowTokenClass = resolvedWindowTokenClass;

            final Class<?>[] positionChildAtParams =
                    new Class<?>[] {int.class, windowContainerClass, boolean.class};

            // ----------------------------------------------------------------------------
            // Step 1: the corrective hooks MUST be installed before the Session hooks.
            // ----------------------------------------------------------------------------
            final boolean displayAreaHooked = hookVoidMethod(
                    resolvedDisplayAreaClass, "positionChildAt", positionChildAtParams,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            beforeDisplayAreaPositionChildAt(param);
                        }
                    });

            final boolean windowContainerHooked = hookVoidMethod(
                    windowContainerClass, "positionChildAt", positionChildAtParams,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            beforeWindowContainerPositionChildAt(param);
                        }
                    });

            if (!displayAreaHooked || !windowContainerHooked) {
                logInit("positionChildAt hooks incomplete (DisplayArea=" + displayAreaHooked
                        + ", WindowContainer=" + windowContainerHooked
                        + "), skipping Session hooks (no-op)");
                return;
            }

            // ----------------------------------------------------------------------------
            // Step 2: only now arm the Session hooks, and only touch the depth counter.
            // ----------------------------------------------------------------------------
            if (sessionClass == null || iWindowClass == null) {
                logInit("Session/IWindow classes missing, position hooks stay inert (no-op)");
                return;
            }

            final XC_MethodHook sessionReorderCallback = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    enterSessionReorder();
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    exitSessionReorder();
                }
            };

            final boolean bringToFrontHooked = hookVoidMethod(
                    sessionClass, "bringToFront", new Class<?>[] {iWindowClass},
                    sessionReorderCallback);
            final boolean bringToBackHooked = hookVoidMethod(
                    sessionClass, "bringToBack", new Class<?>[] {iWindowClass, iWindowClass},
                    sessionReorderCallback);

            if (bringToFrontHooked && bringToBackHooked) {
                logInit("v" + MODULE_VERSION
                        + " hooked Session.bringToFront/bringToBack"
                        + " + DisplayArea/WindowContainer.positionChildAt");
            } else {
                logInit("Session hooks incomplete (bringToFront=" + bringToFrontHooked
                        + ", bringToBack=" + bringToBackHooked + ")");
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + " init error");
            XposedBridge.log(t);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Hooking helpers
    // ---------------------------------------------------------------------------------------

    /**
     * Resolves {@code className} in {@code classLoader}.
     *
     * @return the resolved class, or {@code null} when it is unavailable in this ROM build
     */
    private static Class<?> resolveClass(String className, ClassLoader classLoader) {
        try {
            return XposedHelpers.findClass(className, classLoader);
        } catch (Throwable t) {
            logInit("could not resolve " + className + " (" + t + ")");
            return null;
        }
    }

    /**
     * Hooks a {@code void} method by exact name and parameter types.
     *
     * <p>The method is resolved with {@link XposedHelpers#findMethodExact(Class, String, Object...)}
     * and its return type is verified with {@code method.getReturnType() == void.class} before
     * hooking. A non-void method is never hooked (skipping the original body of a method with a
     * return value would be incorrect), and a warning is logged with {@link #TAG}.
     *
     * @param clazz      declaring or inheriting class
     * @param name       exact method name
     * @param paramTypes exact parameter types
     * @param callback   the hook callback to install
     * @return {@code true} when the hook was installed, {@code false} otherwise
     */
    private static boolean hookVoidMethod(Class<?> clazz, String name, Class<?>[] paramTypes,
            XC_MethodHook callback) {
        try {
            final Method method = XposedHelpers.findMethodExact(clazz, name, (Object[]) paramTypes);
            if (method == null) {
                logInit("warning: " + clazz.getName() + "#" + name + " not found, skipping hook");
                return false;
            }
            if (method.getReturnType() != void.class) {
                logInit("warning: " + clazz.getName() + "#" + name
                        + " returns " + method.getReturnType().getName()
                        + " instead of void, skipping hook");
                return false;
            }
            XposedBridge.hookMethod(method, callback);
            return true;
        } catch (Throwable t) {
            logInit("warning: " + clazz.getName() + "#" + name
                    + " unavailable (" + t + "), skipping hook");
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------
    // positionChildAt interception
    // ---------------------------------------------------------------------------------------

    /**
     * {@code beforeHookedMethod} body for {@code DisplayArea#positionChildAt(int,
     * WindowContainer, boolean)}.
     *
     * <p>Complete no-op unless the current thread is inside our own
     * {@code Session#bringToFront / bringToBack} interception. Inside that window:
     * <ul>
     *   <li>a {@code DisplayArea} child is never repositioned: the call is cancelled, so
     *       {@code Leaf:3:12} can never be hoisted above {@code ImePlaceholder:13:14},</li>
     *   <li>{@code includingParents} is forced to {@code false} so nothing is ever propagated
     *       past the {@code DisplayArea} boundary,</li>
     *   <li>a {@code WindowToken} move is clamped to a layer-safe index among the
     *       {@code DisplayArea}'s own children (e.g. tokens across layers 3..12 inside
     *       {@code Leaf:3:12}), preventing lower-layer tokens from climbing over higher-layer
     *       siblings while preserving multi-freeform stacking.</li>
     * </ul>
     *
     * @param param hook parameter of the in-flight {@code DisplayArea#positionChildAt} call
     */
    private void beforeDisplayAreaPositionChildAt(XC_MethodHook.MethodHookParam param) {
        // Fast path: outside Session reordering this hook does nothing at all.
        if (!isInSessionReorder()) {
            return;
        }
        if (param.args == null || param.args.length < 3 || param.args[1] == null) {
            return;
        }

        final Object child = param.args[1];
        if (displayAreaClass.isInstance(child)) {
            // Never allow Session.bringToFront/bringToBack to reposition a DisplayArea
            // (e.g. Leaf:3:12 above ImePlaceholder:13:14).
            param.setResult(null);
            return;
        }

        // Never propagate includingParents past the DisplayArea boundary.
        param.args[2] = Boolean.FALSE;

        if (windowTokenClass.isInstance(child) && param.args[0] instanceof Integer) {
            final int requestedPos = ((Integer) param.args[0]).intValue();
            clampTokenPosition(param, param.thisObject, child, requestedPos);
        }
    }

    /**
     * {@code beforeHookedMethod} body for {@code WindowContainer#positionChildAt(int,
     * WindowContainer, boolean)}.
     *
     * <p>Complete no-op unless the current thread is inside our own
     * {@code Session#bringToFront / bringToBack} interception. Inside that window a
     * {@code DisplayArea} child is never repositioned, and as belt-and-suspenders any
     * {@code includingParents = true} request that reaches a {@code DisplayArea} is downgraded
     * to {@code false}.
     *
     * @param param hook parameter of the in-flight {@code WindowContainer#positionChildAt} call
     */
    private void beforeWindowContainerPositionChildAt(XC_MethodHook.MethodHookParam param) {
        // Fast path: outside Session reordering this hook does nothing at all.
        if (!isInSessionReorder()) {
            return;
        }
        if (param.args == null || param.args.length < 3 || param.args[1] == null) {
            return;
        }

        if (displayAreaClass.isInstance(param.args[1])) {
            param.setResult(null);
            return;
        }

        // Belt-and-suspenders: never propagate includingParents past the DisplayArea boundary.
        if (displayAreaClass.isInstance(param.thisObject)
                && Boolean.TRUE.equals(param.args[2])) {
            param.args[2] = Boolean.FALSE;
        }
    }

    /**
     * Clamps a {@code WindowToken} move to an index inside {@code tokenParent#mChildren} that
     * keeps the token within its own window layer.
     *
     * <p>{@code requestedPos} is interpreted the way {@code WindowContainer#positionChildAt}
     * does: {@code Integer.MAX_VALUE} (or anything {@code >= size - 1}) means "to the top",
     * {@code Integer.MIN_VALUE} (or anything {@code <= 0}) means "to the bottom", anything else
     * is a concrete index that is left untouched. For top / bottom moves the target index is
     * clamped so the token never crosses a sibling with a strictly higher / lower layer. When
     * the clamped index equals the token's current index the whole call is cancelled.
     *
     * <p>On <b>any</b> {@link Throwable} (e.g. a non-{@code WindowToken} child whose
     * {@code getWindowLayerFromType} cannot be resolved) the error is logged through
     * {@link #logError} and the move is cancelled with {@code param.setResult(null)} so the
     * token simply stays where it is instead of jumping to {@code MAX_VALUE} /
     * {@code MIN_VALUE}.
     *
     * @param param        hook parameter of the in-flight {@code positionChildAt} call
     * @param tokenParent  the {@code WindowContainer} whose {@code mChildren} is being reordered
     * @param token        the {@code WindowToken} child being moved
     * @param requestedPos the unmodified first argument of {@code positionChildAt}
     */
    private void clampTokenPosition(XC_MethodHook.MethodHookParam param, Object tokenParent,
            Object token, int requestedPos) {
        try {
            final List<?> children =
                    (List<?>) XposedHelpers.getObjectField(tokenParent, "mChildren");
            if (children == null) {
                logErrorOnce("clampTokenPosition: mChildren is null, cancelling move");
                param.setResult(null);
                return;
            }

            final int size = children.size();
            final int oldIndex = children.indexOf(token);
            if (oldIndex < 0) {
                // Token is not a child of this container: nothing to clamp.
                return;
            }

            final boolean toTop = (requestedPos == Integer.MAX_VALUE || requestedPos >= size - 1);
            final boolean toBottom = (requestedPos == Integer.MIN_VALUE || requestedPos <= 0);
            if (!toTop && !toBottom) {
                // Concrete middle index requested: keep it, includingParents is already false.
                return;
            }

            final int myLayer = layerOf(token);
            final int targetPos;
            if (toTop) {
                // Highest index that still keeps the token <= its own window layer.
                int best = 0;
                for (int i = size - 1; i >= 0; i--) {
                    if (i == oldIndex) {
                        continue;
                    }
                    if (layerOf(children.get(i)) <= myLayer) {
                        best = (i > oldIndex) ? i : (i + 1);
                        break;
                    }
                }
                targetPos = best;
            } else {
                // Lowest index that still keeps the token >= its own window layer.
                int best = size - 1;
                for (int i = 0; i < size; i++) {
                    if (i == oldIndex) {
                        continue;
                    }
                    if (layerOf(children.get(i)) >= myLayer) {
                        best = (i < oldIndex) ? i : (i - 1);
                        break;
                    }
                }
                targetPos = best;
            }

            if (targetPos == oldIndex) {
                // Already in place: skip the original call entirely.
                param.setResult(null);
            } else {
                param.args[0] = Integer.valueOf(targetPos);
            }
        } catch (Throwable t) {
            logError("clampTokenPosition failed, cancelling move", t);
            param.setResult(null);
        }
    }

    /**
     * Reads the window layer of a {@code WindowToken} through
     * {@code WindowToken#getWindowLayerFromType()}.
     *
     * @param windowToken the child being compared; must be a {@code WindowToken}
     * @return the window layer value
     * @throws IllegalStateException if the call returns {@code null}; a non-{@code WindowToken}
     *                               child makes the reflective call throw, which the caller
     *                               turns into a safe no-op
     */
    private static int layerOf(Object windowToken) {
        final Integer layer =
                (Integer) XposedHelpers.callMethod(windowToken, "getWindowLayerFromType");
        if (layer == null) {
            throw new IllegalStateException("getWindowLayerFromType returned null");
        }
        return layer.intValue();
    }

    // ---------------------------------------------------------------------------------------
    // Re-entrant depth counter
    // ---------------------------------------------------------------------------------------

    /** Increments the current thread's Session-reorder depth. */
    private static void enterSessionReorder() {
        final Integer depth = SESSION_REORDER_DEPTH.get();
        SESSION_REORDER_DEPTH.set(Integer.valueOf(depth == null ? 1 : depth.intValue() + 1));
    }

    /**
     * Decrements the current thread's Session-reorder depth. Removes the {@link ThreadLocal}
     * entry as soon as the depth drops to {@code <= 0} so pooled Binder threads never retain
     * any state.
     */
    private static void exitSessionReorder() {
        final Integer depth = SESSION_REORDER_DEPTH.get();
        if (depth == null || depth.intValue() <= 1) {
            SESSION_REORDER_DEPTH.remove();
            return;
        }
        SESSION_REORDER_DEPTH.set(Integer.valueOf(depth.intValue() - 1));
    }

    /** @return {@code true} while the current thread is inside a hooked Session reorder call */
    private static boolean isInSessionReorder() {
        final Integer depth = SESSION_REORDER_DEPTH.get();
        return depth != null && depth.intValue() > 0;
    }

    // ---------------------------------------------------------------------------------------
    // Logging
    // ---------------------------------------------------------------------------------------

    /**
     * Logs an initialisation message. Init logging is always emitted (never rate-limited).
     *
     * @param message message without the {@link #TAG} prefix
     */
    private static void logInit(String message) {
        XposedBridge.log(TAG + " " + message);
    }

    /**
     * Rate-limited runtime error logging: the first {@link #MAX_ERROR_LOGS} errors are logged,
     * the next one emits a single suppression notice, and everything after that is silent.
     *
     * @param message error description without the {@link #TAG} prefix
     * @param t       optional throwable, may be {@code null}
     */
    private static void logError(String message, Throwable t) {
        final int count = ERROR_LOG_COUNT.incrementAndGet();
        if (count <= MAX_ERROR_LOGS) {
            XposedBridge.log(TAG + " " + message + (t == null ? "" : " (" + t + ")"));
            if (t != null) {
                XposedBridge.log(t);
            }
        } else if (count == MAX_ERROR_LOGS + 1) {
            XposedBridge.log(TAG + " further runtime errors suppressed (limit "
                    + MAX_ERROR_LOGS + " reached)");
        }
    }

    /**
     * Rate-limited runtime error logging for messages without a throwable.
     *
     * @param message error description without the {@link #TAG} prefix
     */
    private static void logErrorOnce(String message) {
        logError(message, null);
    }
}
