package com.habbashx.larvey.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Android compatibility shims for the vendored Larvey sources.
 *
 * <p>Upstream targets Java 17, but Android 10 (API 29) lacks the Java 10-11
 * collection factories (List.copyOf, Map.of), Optional.isEmpty, String.strip
 * and Files.readString. These helpers use only Java 8 APIs.</p>
 */
public final class Compat {

    private Compat() {
    }

    public static <T> List<T> listCopyOf(Collection<? extends T> values) {
        return Collections.unmodifiableList(new ArrayList<>(values));
    }

    public static <K, V> Map<K, V> mapCopyOf(Map<? extends K, ? extends V> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    public static <T> Set<T> setCopyOf(Collection<? extends T> values) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }

    public static <K, V> Map<K, V> emptyMap() {
        return Collections.emptyMap();
    }

    public static String readString(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    public static void writeString(Path path, String text) throws IOException {
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
    }
}
