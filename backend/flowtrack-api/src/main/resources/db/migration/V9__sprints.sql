CREATE TABLE sprints (
 id BIGSERIAL PRIMARY KEY,
 project_id BIGINT NOT NULL REFERENCES projects(id),
 name VARCHAR(120) NOT NULL CHECK(length(trim(name))>0),
 goal VARCHAR(2000) NOT NULL DEFAULT '',
 state VARCHAR(20) NOT NULL DEFAULT 'PLANNED' CHECK(state IN ('PLANNED','ACTIVE','COMPLETED')),
 start_date DATE NOT NULL,
 end_date DATE NOT NULL CHECK(end_date>=start_date),
 started_at TIMESTAMPTZ,
 completed_at TIMESTAMPTZ,
 version BIGINT NOT NULL DEFAULT 0,
 UNIQUE(id,project_id)
);
CREATE UNIQUE INDEX one_active_sprint_per_project ON sprints(project_id) WHERE state='ACTIVE';
ALTER TABLE issues ADD CONSTRAINT issue_id_project UNIQUE(id,project_id);
CREATE TABLE sprint_issues (
 sprint_id BIGINT NOT NULL,
 issue_id BIGINT PRIMARY KEY,
 project_id BIGINT NOT NULL,
 ordering BIGINT NOT NULL,
 FOREIGN KEY(sprint_id,project_id) REFERENCES sprints(id,project_id),
 FOREIGN KEY(issue_id,project_id) REFERENCES issues(id,project_id) ON DELETE CASCADE
);
CREATE INDEX sprint_contents ON sprint_issues(sprint_id,ordering);
CREATE TABLE sprint_results (
 sprint_id BIGINT NOT NULL REFERENCES sprints(id),
 issue_key TEXT NOT NULL,
 title TEXT NOT NULL,
 status TEXT NOT NULL,
 PRIMARY KEY(sprint_id,issue_key)
);