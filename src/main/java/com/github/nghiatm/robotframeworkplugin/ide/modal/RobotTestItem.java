package com.github.nghiatm.robotframeworkplugin.ide.modal;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.nghiatm.robotframeworkplugin.ide.execution.UriCache;

import java.net.URI;
import java.util.Arrays;
import java.util.Objects;

public class RobotTestItem {
    @JsonProperty
    private final String type;
    @JsonProperty
    private final String id;
    @JsonProperty
    private final String name;
    @JsonProperty
    private final String longname;
    @JsonProperty
    private final Integer lineno;
    @JsonProperty
    private final String description;
    @JsonProperty
    private final String uri;
    @JsonProperty
    private final String relSource;
    @JsonProperty
    private final String source;
    @JsonProperty
    private final Boolean needsParseInclude;
    @JsonProperty
    private RobotTestItem[] children;
    @JsonProperty
    private final Range range;
    @JsonProperty
    private final String error;
    @JsonProperty
    private final String[] tags;
    @JsonProperty
    private final Boolean rpa;

    @JsonIgnore
    private final URI realUri;


    public RobotTestItem(
            @JsonProperty("type") String type,
            @JsonProperty("id") String id,
            @JsonProperty("name") String name,
            @JsonProperty("longname") String longname,
            @JsonProperty("lineno") Integer lineno,
            @JsonProperty("description") String description,
            @JsonProperty("uri") String uri,
            @JsonProperty("relSource") String relSource,
            @JsonProperty("source") String source,
            @JsonProperty("needsParseInclude") Boolean needsParseInclude,
            @JsonProperty("children") RobotTestItem[] children,
            @JsonProperty("range") Range range,
            @JsonProperty("error") String error,
            @JsonProperty("tags") String[] tags,
            @JsonProperty("rpa") Boolean rpa
    ) {
        this.type = type;
        this.id = id;
        this.name = name;
        this.longname = longname;
        this.lineno = lineno;
        this.description = description;
        this.uri = uri;
        this.relSource = relSource;
        this.source = source;
        this.needsParseInclude = needsParseInclude;
        this.children = children;
        this.range = range;
        this.error = error;
        this.tags = tags;
        this.rpa = rpa;
        this.realUri = (uri != null) ? UriCache.get(uri) : null;
    }

    public boolean isSameUri(String uri) {
        if (realUri == null || uri == null) return false;
        URI otherUri = UriCache.get(uri);
        return Objects.equals(otherUri.getScheme(), realUri.getScheme()) &&
                Objects.equals(otherUri.getPath(), realUri.getPath());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RobotTestItem)) return false;
        RobotTestItem other = (RobotTestItem) o;
        return Objects.equals(needsParseInclude, other.needsParseInclude) &&
                Objects.equals(type, other.type) &&
                Objects.equals(id, other.id) &&
                Objects.equals(name, other.name) &&
                Objects.equals(longname, other.longname) &&
                Objects.equals(description, other.description) &&
                Objects.equals(uri, other.uri) &&
                Objects.equals(relSource, other.relSource) &&
                Arrays.equals(children, other.children) &&
                Objects.equals(range, other.range) &&
                Objects.equals(error, other.error) &&
                Arrays.equals(tags, other.tags);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(needsParseInclude, type, id, name, longname, description, uri, relSource, range, error);
        result = 31 * result + Arrays.hashCode(children);
        result = 31 * result + Arrays.hashCode(tags);
        return result;
    }

    // Getters and setters can be added as needed
}