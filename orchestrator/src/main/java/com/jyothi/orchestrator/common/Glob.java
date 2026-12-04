package com.jyothi.orchestrator.common;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Path globs over repository-relative paths with {@code /} separators: {@code *} matches within one
 * segment, {@code **} across segments, and {@code **}{@code /} also matches zero directories, so
 * {@code service/**}{@code /*.md} matches {@code service/README.md}.
 */
public final class Glob {

    private static final Map<String, Pattern> CACHE = new ConcurrentHashMap<>();

    private Glob() {}

    public static boolean matches(String glob, String path) {
        return CACHE.computeIfAbsent(glob, Glob::compile).matcher(path).matches();
    }

    public static boolean matchesAny(Collection<String> globs, String path) {
        return globs.stream().anyMatch(g -> matches(g, path));
    }

    /**
     * Conservative containment check used by workflow validation: {@code inner} only matches paths that
     * {@code outer} matches. Supports outer globs of the form {@code prefix/**} or exact equality.
     */
    public static boolean contains(String outer, String inner) {
        if (outer.equals(inner)) {
            return true;
        }
        if (outer.endsWith("/**")) {
            String prefix = outer.substring(0, outer.length() - 2);
            return inner.startsWith(prefix) && !inner.substring(prefix.length()).contains("..");
        }
        return false;
    }

    private static Pattern compile(String glob) {
        StringBuilder re = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                boolean doubleStar = i + 1 < glob.length() && glob.charAt(i + 1) == '*';
                if (doubleStar) {
                    boolean slashAfter = i + 2 < glob.length() && glob.charAt(i + 2) == '/';
                    re.append(slashAfter ? "(?:.*/)?" : ".*");
                    i += slashAfter ? 2 : 1;
                } else {
                    re.append("[^/]*");
                }
            } else if (c == '?') {
                re.append("[^/]");
            } else {
                re.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(re.toString());
    }
}
