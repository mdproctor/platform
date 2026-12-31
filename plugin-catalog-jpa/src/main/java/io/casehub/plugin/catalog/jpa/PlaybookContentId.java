package io.casehub.plugin.catalog.jpa;

import java.io.Serializable;
import java.util.Objects;

public class PlaybookContentId implements Serializable {

    private String name;
    private String version;

    public PlaybookContentId() {}

    public PlaybookContentId(String name, String version) {
        this.name = name;
        this.version = version;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PlaybookContentId that)) return false;
        return Objects.equals(name, that.name) && Objects.equals(version, that.version);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, version);
    }
}
