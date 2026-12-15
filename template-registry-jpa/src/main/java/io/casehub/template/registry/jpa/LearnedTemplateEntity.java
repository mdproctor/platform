package io.casehub.template.registry.jpa;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "learned_template",
       uniqueConstraints = @UniqueConstraint(
               name = "uq_learned_template",
               columnNames = {"namespace", "canonical", "template_pattern"}),
       indexes = @Index(name = "idx_lt_namespace", columnList = "namespace"))
public class LearnedTemplateEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(nullable = false)
    public String namespace;

    @Column(nullable = false)
    public String canonical;

    @Column(name = "template_pattern", nullable = false, columnDefinition = "TEXT")
    public String templatePattern;

    @Column(name = "field_types", nullable = false, columnDefinition = "TEXT")
    public String fieldTypes;

    @Column(name = "learned_at", nullable = false)
    public Instant learnedAt;
}
