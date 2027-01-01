package com.muoniumplayer.compat.slf4j;

import org.apache.logging.log4j.LogManager;

/**
 * 1.7.10 GTNH 专用 SLF4J LoggerFactory 兼容实现，底层直接转发给 Minecraft 内置 Log4j2。
 */
public final class LoggerFactory {

    private LoggerFactory() {
    }

    public static Logger getLogger(String name) {
        return new Log4jAdapter(LogManager.getLogger(name != null ? name : "muonium"));
    }

    public static Logger getLogger(Class<?> clazz) {
        return getLogger(clazz != null ? clazz.getName() : "muonium");
    }

    private static final class Log4jAdapter implements Logger {
        private final org.apache.logging.log4j.Logger delegate;

        private Log4jAdapter(org.apache.logging.log4j.Logger delegate) {
            this.delegate = delegate;
        }

        private static String formatMsg(String format, Object... args) {
            if (format == null || args == null || args.length == 0) {
                return format;
            }
            StringBuilder sb = new StringBuilder(format.length() + 32);
            int argIndex = 0;
            int pos = 0;
            while (pos < format.length()) {
                int idx = format.indexOf("{}", pos);
                if (idx < 0 || argIndex >= args.length) {
                    sb.append(format, pos, format.length());
                    break;
                }
                sb.append(format, pos, idx);
                sb.append(args[argIndex++]);
                pos = idx + 2;
            }
            return sb.toString();
        }

        private static Throwable trailingThrowable(Object[] args) {
            if (args != null && args.length > 0 && args[args.length - 1] instanceof Throwable) {
                return (Throwable) args[args.length - 1];
            }
            return null;
        }

        @Override
        public String getName() {
            return delegate.getName();
        }

        @Override
        public boolean isTraceEnabled() {
            return delegate.isTraceEnabled();
        }

        @Override
        public void trace(String msg) {
            delegate.trace(msg);
        }

        @Override
        public void trace(String format, Object arg) {
            delegate.trace(formatMsg(format, arg));
        }

        @Override
        public void trace(String format, Object arg1, Object arg2) {
            delegate.trace(formatMsg(format, arg1, arg2));
        }

        @Override
        public void trace(String format, Object... arguments) {
            Throwable t = trailingThrowable(arguments);
            if (t != null) {
                delegate.trace(formatMsg(format, arguments), t);
            } else {
                delegate.trace(formatMsg(format, arguments));
            }
        }

        @Override
        public void trace(String msg, Throwable t) {
            delegate.trace(msg, t);
        }

        @Override
        public boolean isDebugEnabled() {
            return delegate.isDebugEnabled();
        }

        @Override
        public void debug(String msg) {
            delegate.debug(msg);
        }

        @Override
        public void debug(String format, Object arg) {
            delegate.debug(formatMsg(format, arg));
        }

        @Override
        public void debug(String format, Object arg1, Object arg2) {
            delegate.debug(formatMsg(format, arg1, arg2));
        }

        @Override
        public void debug(String format, Object... arguments) {
            Throwable t = trailingThrowable(arguments);
            if (t != null) {
                delegate.debug(formatMsg(format, arguments), t);
            } else {
                delegate.debug(formatMsg(format, arguments));
            }
        }

        @Override
        public void debug(String msg, Throwable t) {
            delegate.debug(msg, t);
        }

        @Override
        public boolean isInfoEnabled() {
            return delegate.isInfoEnabled();
        }

        @Override
        public void info(String msg) {
            delegate.info(msg);
        }

        @Override
        public void info(String format, Object arg) {
            delegate.info(formatMsg(format, arg));
        }

        @Override
        public void info(String format, Object arg1, Object arg2) {
            delegate.info(formatMsg(format, arg1, arg2));
        }

        @Override
        public void info(String format, Object... arguments) {
            Throwable t = trailingThrowable(arguments);
            if (t != null) {
                delegate.info(formatMsg(format, arguments), t);
            } else {
                delegate.info(formatMsg(format, arguments));
            }
        }

        @Override
        public void info(String msg, Throwable t) {
            delegate.info(msg, t);
        }

        @Override
        public boolean isWarnEnabled() {
            return delegate.isWarnEnabled();
        }

        @Override
        public void warn(String msg) {
            delegate.warn(msg);
        }

        @Override
        public void warn(String format, Object arg) {
            delegate.warn(formatMsg(format, arg));
        }

        @Override
        public void warn(String format, Object arg1, Object arg2) {
            delegate.warn(formatMsg(format, arg1, arg2));
        }

        @Override
        public void warn(String format, Object... arguments) {
            Throwable t = trailingThrowable(arguments);
            if (t != null) {
                delegate.warn(formatMsg(format, arguments), t);
            } else {
                delegate.warn(formatMsg(format, arguments));
            }
        }

        @Override
        public void warn(String msg, Throwable t) {
            delegate.warn(msg, t);
        }

        @Override
        public boolean isErrorEnabled() {
            return delegate.isErrorEnabled();
        }

        @Override
        public void error(String msg) {
            delegate.error(msg);
        }

        @Override
        public void error(String format, Object arg) {
            delegate.error(formatMsg(format, arg));
        }

        @Override
        public void error(String format, Object arg1, Object arg2) {
            delegate.error(formatMsg(format, arg1, arg2));
        }

        @Override
        public void error(String format, Object... arguments) {
            Throwable t = trailingThrowable(arguments);
            if (t != null) {
                delegate.error(formatMsg(format, arguments), t);
            } else {
                delegate.error(formatMsg(format, arguments));
            }
        }

        @Override
        public void error(String msg, Throwable t) {
            delegate.error(msg, t);
        }
    }
}
