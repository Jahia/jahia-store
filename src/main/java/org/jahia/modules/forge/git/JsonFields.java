package org.jahia.modules.forge.git;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.apache.commons.lang.StringUtils;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One JSON object of {@code store.json}: the document itself, a version, a tab or a translation.
 * The accessors apply the rules of docs/git-backed-modules.md and name the object and the field
 * in each refusal.
 */
final class JsonFields {

    /** A Maven coordinate segment, which is also what the proxy URL and a node name accept. */
    static final Pattern SAFE_COORDINATE = Pattern.compile("^(?!\\.{1,2}$)[A-Za-z0-9._-]+$");
    /** A path inside the repository: relative, and never climbing out of it. */
    static final Pattern SAFE_REPOSITORY_PATH = Pattern.compile("^(?!/)(?!.*(^|/)\\.\\.(/|$))[^\\\\\\r\\n]+$");

    private final String where;
    private final JSONObject fields;

    private JsonFields(String where, JSONObject fields) {
        this.where = where;
        this.fields = fields;
    }

    /**
     * @param where   the name of the file, for the refusals
     * @param content the text of the file
     * @throws StoreManifestException when the text is not a JSON object
     */
    static JsonFields parse(String where, String content) {
        if (StringUtils.isBlank(content)) {
            throw new StoreManifestException(where + " is empty");
        }
        String text = content.charAt(0) == '﻿' ? content.substring(1) : content;
        if (!text.trim().startsWith("{")) {
            throw new StoreManifestException(where + " must be a JSON object");
        }
        try {
            return new JsonFields(where, new JSONObject(text));
        } catch (JSONException e) {
            throw new StoreManifestException(where + " is not valid JSON: " + e.getMessage(), e);
        }
    }

    /** What a refusal calls this object. */
    String where() {
        return where;
    }

    /** Refuse a field the contract does not name, so a misspelt field is never silently ignored. */
    JsonFields allow(String... names) {
        Set<String> allowed = new HashSet<>(Arrays.asList(names));
        Set<String> unknown = new TreeSet<>();
        for (Iterator<?> keys = fields.keys(); keys.hasNext();) {
            String key = String.valueOf(keys.next());
            if (!allowed.contains(key)) {
                unknown.add(key);
            }
        }
        if (!unknown.isEmpty()) {
            throw new StoreManifestException(where + " holds a field the store does not know: '" + unknown.iterator().next() + "'");
        }
        return this;
    }

    private Object raw(String field) {
        Object value = fields.opt(field);
        return value == null || JSONObject.NULL.equals(value) ? null : value;
    }

    String mandatory(String field) {
        String value = optional(field);
        if (value == null) {
            throw new StoreManifestException(where + " lacks the mandatory field '" + field + "'");
        }
        return value;
    }

    /** A text field, trimmed, or null when absent or blank. A number is refused: a version such as 8.2 is text. */
    String optional(String field) {
        Object value = raw(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String)) {
            throw new StoreManifestException(where + " field '" + field + "' must be a text between quotes");
        }
        return StringUtils.trimToNull((String) value);
    }

    /** A field that is an array of texts; empty when absent. */
    List<String> stringList(String field) {
        List<String> result = new ArrayList<>();
        Object value = raw(field);
        if (value == null) {
            return result;
        }
        if (!(value instanceof JSONArray)) {
            throw new StoreManifestException(where + " field '" + field + "' must be an array");
        }
        JSONArray array = (JSONArray) value;
        for (int i = 0; i < array.length(); i++) {
            Object item = array.opt(i);
            if (!(item instanceof String) || StringUtils.isBlank((String) item)) {
                throw new StoreManifestException(where + " field '" + field + "' must hold texts between quotes only");
            }
            result.add(((String) item).trim());
        }
        return result;
    }

    /** A boolean field; the default when absent. */
    boolean bool(String field, boolean defaultValue) {
        Object value = raw(field);
        if (value == null) {
            return defaultValue;
        }
        if (!(value instanceof Boolean)) {
            throw new StoreManifestException(where + " field '" + field + "' must be true or false");
        }
        return (Boolean) value;
    }

    /** A field that names a path inside the repository, without a leading {@code ./}, or null when absent. */
    String repositoryPath(String field) {
        String value = optional(field);
        return value == null ? null : safePath(field, value);
    }

    /** An array field whose items name paths inside the repository. */
    List<String> repositoryPaths(String field) {
        List<String> paths = new ArrayList<>();
        for (String path : stringList(field)) {
            paths.add(safePath(field, path));
        }
        return paths;
    }

    /** A field that names a Markdown file of the repository, or null when absent. */
    String markdownFile(String field) {
        String path = repositoryPath(field);
        if (path != null && !path.toLowerCase().endsWith(".md")) {
            throw new StoreManifestException(where + " field '" + field + "' must name a Markdown file: " + path);
        }
        return path;
    }

    private String safePath(String field, String value) {
        String path = StringUtils.removeStart(value, "./");
        if (path.isEmpty() || path.contains("://") || !SAFE_REPOSITORY_PATH.matcher(path).matches()) {
            throw new StoreManifestException(where + " field '" + field + "' must be a relative path inside the repository: " + value);
        }
        return path;
    }

    /** A field whose value is a Maven coordinate segment. */
    String coordinate(String field) {
        String value = mandatory(field);
        if (!SAFE_COORDINATE.matcher(value).matches()) {
            throw new StoreManifestException(where + " field '" + field + "' must hold letters, digits, '.', '_' and '-' only: " + value);
        }
        return value;
    }

    /** A field whose value is an absolute http or https URL, or null when absent. */
    String url(String field) {
        String value = optional(field);
        if (value == null) {
            return null;
        }
        checkUrl(where, field, value);
        return value;
    }

    /** Refuse a value that is not an absolute http or https URL. */
    static void checkUrl(String where, String field, String value) {
        httpUrl(where + " field '" + field + "'", value);
    }

    /** The value as a URI; refused, in a message that starts with {@code what}, unless it is an absolute http or https URL. */
    static URI httpUrl(String what, String value) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new StoreManifestException(what + " is not a valid URL: " + value, e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!uri.isAbsolute() || uri.getHost() == null || !("http".equals(scheme) || "https".equals(scheme))) {
            throw new StoreManifestException(what + " must be an absolute http or https URL: " + value);
        }
        return uri;
    }

    /** The objects of a field that is an array of objects, each named {@code <what> <index>}; empty when absent. */
    List<JsonFields> objects(String field, String what) {
        List<JsonFields> result = new ArrayList<>();
        Object value = raw(field);
        if (value == null) {
            return result;
        }
        if (!(value instanceof JSONArray)) {
            throw new StoreManifestException(where + " field '" + field + "' must be an array");
        }
        JSONArray array = (JSONArray) value;
        for (int i = 0; i < array.length(); i++) {
            Object item = array.opt(i);
            if (!(item instanceof JSONObject)) {
                throw new StoreManifestException(where + " field '" + field + "' must hold objects only");
            }
            result.add(new JsonFields(where + " " + what + " " + (i + 1), (JSONObject) item));
        }
        return result;
    }

    /** The keys of a field that is an object of objects, in alphabetical order; empty when absent. */
    Set<String> keys(String field) {
        Set<String> result = new TreeSet<>();
        Object value = raw(field);
        if (value == null) {
            return result;
        }
        if (!(value instanceof JSONObject)) {
            throw new StoreManifestException(where + " field '" + field + "' must be an object");
        }
        for (Iterator<?> keys = ((JSONObject) value).keys(); keys.hasNext();) {
            result.add(String.valueOf(keys.next()));
        }
        return result;
    }

    /** One entry of a field that is an object of objects, named {@code <what> <key>}. */
    JsonFields object(String field, String key, String what) {
        Object value = ((JSONObject) raw(field)).opt(key);
        if (!(value instanceof JSONObject)) {
            throw new StoreManifestException(where + " field '" + field + "' must hold objects only");
        }
        return new JsonFields(where + " " + what + " " + key, (JSONObject) value);
    }

    /** The same object under another name, once the refusals can name it better than by its index. */
    JsonFields named(String name) {
        return new JsonFields(name, fields);
    }
}
