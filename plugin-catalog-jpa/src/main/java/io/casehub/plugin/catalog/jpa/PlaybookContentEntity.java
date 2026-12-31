package io.casehub.plugin.catalog.jpa;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "playbook_content")
@IdClass(PlaybookContentId.class)
public class PlaybookContentEntity {

    @Id
    @Column(length = 255)
    private String name;

    @Id
    @Column(length = 64)
    private String version;

    @Lob
    private String content;

    @Column(name = "stored_at")
    private Instant storedAt;

    public PlaybookContentEntity() {}

    public PlaybookContentEntity(String name, String version, String content) {
        this.name = name;
        this.version = version;
        this.content = content;
        this.storedAt = Instant.now();
    }

    public String getName() { return name; }
    public String getVersion() { return version; }
    public String getContent() { return content; }
    public Instant getStoredAt() { return storedAt; }

    public void setContent(String content) {
        this.content = content;
        this.storedAt = Instant.now();
    }
}
