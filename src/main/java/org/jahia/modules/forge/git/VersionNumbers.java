package org.jahia.modules.forge.git;

import java.math.BigInteger;
import java.util.Comparator;
import java.util.regex.Pattern;

/** What a version number of {@code store.json} may be, and how two of them order. */
public final class VersionNumbers {

    /** A Maven version: it starts with a digit and holds letters, digits, '.', '_' and '-'. */
    private static final Pattern VERSION = Pattern.compile("^\\d[A-Za-z0-9._-]*$");

    private VersionNumbers() {
    }

    public static boolean isValid(String number) {
        return number != null && VERSION.matcher(number).matches();
    }

    /** Newest version first, on the numeric segments, then on the text. */
    public static Comparator<String> newestFirst() {
        return (a, b) -> {
            String[] pa = a.split("\\D+");
            String[] pb = b.split("\\D+");
            int len = Math.max(pa.length, pb.length);
            for (int i = 0; i < len; i++) {
                // A segment is as long as its repository writes it, so it is compared without a size limit.
                int order = segment(pb, i).compareTo(segment(pa, i));
                if (order != 0) {
                    return order;
                }
            }
            return b.compareTo(a);
        };
    }

    private static BigInteger segment(String[] segments, int index) {
        return index < segments.length && !segments[index].isEmpty() ? new BigInteger(segments[index]) : BigInteger.ZERO;
    }
}
