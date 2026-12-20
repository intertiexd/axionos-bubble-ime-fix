package de.robv.android.xposed;

import java.lang.reflect.Member;

/**
 * Compile-only stub of the LSPosed/Xposed API. NEVER packaged into classes.dex.
 */
public abstract class XC_MethodHook {

    public static final class MethodHookParam {
        public Member method;
        public Object thisObject;
        public Object[] args;

        private Object result;
        private Throwable throwable;

        public Object getResult() {
            return result;
        }

        public void setResult(Object result) {
            this.result = result;
        }

        public Throwable getThrowable() {
            return throwable;
        }

        public void setThrowable(Throwable throwable) {
            this.throwable = throwable;
        }
    }

    /** Handle returned by hooking calls; needed so callers compile cleanly. */
    public static class Unhook {
        private Unhook() {
        }
    }
}
