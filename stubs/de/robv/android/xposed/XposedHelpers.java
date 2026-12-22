package de.robv.android.xposed;

import java.lang.reflect.Method;

/**
 * Compile-only stub of the LSPosed/Xposed API. NEVER packaged into classes.dex.
 */
public final class XposedHelpers {

    private XposedHelpers() {
    }

    public static Class<?> findClass(String className, ClassLoader classLoader) {
        return null;
    }

    public static XC_MethodHook.Unhook findAndHookMethod(
            Class<?> clazz, String methodName, Object... parameterTypesAndCallback) {
        return null;
    }

    /**
     * Looks up a method by exact name and parameter types.
     *
     * @param clazz          class to search (superclasses are searched as well)
     * @param methodName     exact method name
     * @param parameterTypes parameter types; may be a {@code Class<?>[]} or plain varargs
     * @return the resolved method
     */
    public static Method findMethodExact(
            Class<?> clazz, String methodName, Object... parameterTypes) {
        return null;
    }

    public static Object getObjectField(Object obj, String fieldName) {
        return null;
    }

    public static Object callMethod(Object obj, String methodName, Object... args) {
        return null;
    }
}
