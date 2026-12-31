CREATE TABLE playbook_content (
    name VARCHAR(255) NOT NULL,
    version VARCHAR(64) NOT NULL,
    content TEXT,
    stored_at TIMESTAMP,
    PRIMARY KEY (name, version)
);
