CREATE TABLE labels (
 id BIGSERIAL PRIMARY KEY,
 project_id BIGINT NOT NULL REFERENCES projects(id),
 name VARCHAR(40) NOT NULL CHECK(length(trim(name))>0),
 UNIQUE(project_id,name),
 UNIQUE(id,project_id)
);
CREATE TABLE issue_labels (
 issue_id BIGINT NOT NULL,
 label_id BIGINT NOT NULL,
 project_id BIGINT NOT NULL,
 PRIMARY KEY(issue_id,label_id),
 FOREIGN KEY(issue_id,project_id) REFERENCES issues(id,project_id) ON DELETE CASCADE,
 FOREIGN KEY(label_id,project_id) REFERENCES labels(id,project_id)
);
CREATE INDEX issue_label_lookup ON issue_labels(label_id,issue_id);
CREATE FUNCTION set_issue_label_project() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 SELECT project_id INTO NEW.project_id FROM issues WHERE id=NEW.issue_id;
 RETURN NEW;
END;
$$;
CREATE TRIGGER issue_label_project BEFORE INSERT OR UPDATE ON issue_labels
FOR EACH ROW EXECUTE FUNCTION set_issue_label_project();
