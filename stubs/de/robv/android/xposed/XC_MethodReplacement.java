package de.robv.android.xposed;

/**
 * Compile-only stub of the LSPosed/Xposed API. NEVER packaged into classes.dex.
 */
public abstract class XC_MethodReplacement extends XC_MethodHook {

    protected abstract Object replaceHookedMethod(MethodHookParam param) throws Throwable;
}
