package com.github.nghiatm.robotframeworkplugin.ide.execution;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

public class UriCache {
    private static final int MAX_SIZE = 512;

    private static final LinkedHashMap<String, URI> cache = new LinkedHashMap<String, URI>(MAX_SIZE, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, URI> eldest) {
            return size() >= MAX_SIZE;
        }
    };

    private UriCache() {}

    public static synchronized URI get(String uri) {
        URI value = cache.get(uri);
        if (value == null) {
            value = URI.create(uri);
            cache.put(uri, value);
        }
        return value;
    }
}
