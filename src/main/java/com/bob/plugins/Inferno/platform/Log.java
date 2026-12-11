package com.bob.plugins.Inferno.platform;

import dev.reverie.api.utilities.Logger;

/** slf4j-style "{}" logging on top of Reverie's Logger. */
public final class Log {
    private final String name;

    private Log(String name) {
        this.name = name;
    }

    public static Log get(Class<?> owner) {
        return new Log(owner.getSimpleName());
    }

    static String format(String pattern, Object... args) {
        StringBuilder sb = new StringBuilder(pattern.length() + 32);
        int from = 0;
        int arg = 0;
        while (true) {
            int at = pattern.indexOf("{}", from);
            if (at < 0 || arg >= args.length) {
                break;
            }
            sb.append(pattern, from, at).append(args[arg++]);
            from = at + 2;
        }
        return sb.append(pattern.substring(from)).toString();
    }

    private static Throwable trailing(Object[] args) {
        return args.length > 0 && args[args.length - 1] instanceof Throwable ? (Throwable) args[args.length - 1] : null;
    }

    public void info(String pattern, Object... args) {
        Logger.info(format(pattern, args));
    }

    public void warn(String pattern, Object... args) {
        Logger.warn("[" + name + "] " + format(pattern, args));
    }

    public void debug(String pattern, Object... args) {
        Logger.debug("[" + name + "] " + format(pattern, args));
    }

    public void error(String pattern, Object... args) {
        Throwable t = trailing(args);
        String text = "[" + name + "] " + format(pattern, args);
        if (t != null) {
            Logger.error(text, t);
        } else {
            Logger.error(text);
        }
    }
}
