CREATE TABLE IF NOT EXISTS learned_template (
    id                UUID         NOT NULL DEFAULT gen_random_uuid(),
    namespace         VARCHAR(255) NOT NULL,
    canonical         VARCHAR(255) NOT NULL,
    template_pattern  TEXT         NOT NULL,
    field_types       TEXT         NOT NULL,
    learned_at        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    PRIMARY KEY (id),
    CONSTRAINT uq_learned_template UNIQUE (namespace, canonical, template_pattern)
);

CREATE INDEX IF NOT EXISTS idx_lt_namespace ON learned_template (namespace);
