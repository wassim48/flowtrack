DO $$
DECLARE
    alice BIGINT;
    bob BIGINT;
    carol BIGINT;
    demo_project BIGINT;
BEGIN
    IF EXISTS (SELECT 1 FROM projects) THEN
        RETURN;
    END IF;

    INSERT INTO users (keycloak_id, email, display_name)
    VALUES ('2e6f2c19-0ab0-44c6-980e-fed28715d101', 'alice@example.test', 'alice')
    ON CONFLICT (keycloak_id) DO NOTHING;
    INSERT INTO users (keycloak_id, email, display_name)
    VALUES ('2e6f2c19-0ab0-44c6-980e-fed28715d102', 'bob@example.test', 'bob')
    ON CONFLICT (keycloak_id) DO NOTHING;
    INSERT INTO users (keycloak_id, email, display_name)
    VALUES ('2e6f2c19-0ab0-44c6-980e-fed28715d103', 'carol@example.test', 'carol')
    ON CONFLICT (keycloak_id) DO NOTHING;

    SELECT id INTO STRICT alice FROM users WHERE keycloak_id = '2e6f2c19-0ab0-44c6-980e-fed28715d101';
    SELECT id INTO STRICT bob FROM users WHERE keycloak_id = '2e6f2c19-0ab0-44c6-980e-fed28715d102';
    SELECT id INTO STRICT carol FROM users WHERE keycloak_id = '2e6f2c19-0ab0-44c6-980e-fed28715d103';

    INSERT INTO projects (project_key, name, description, created_by, next_issue_number)
    VALUES ('DEMO', 'Portail partenaires', 'Projet de démonstration FlowTrack', alice, 5)
    RETURNING id INTO demo_project;

    INSERT INTO project_members (project_id, user_id, project_role)
    VALUES (demo_project, alice, 'PROJECT_ADMIN'),
           (demo_project, bob, 'MEMBER'),
           (demo_project, carol, 'VIEWER');

    INSERT INTO issues (project_id, issue_number, title, status, reporter_id, assignee_id)
    VALUES (demo_project, 1, 'Vérifier les notifications', 'TODO', alice, NULL),
           (demo_project, 2, 'Rédiger le guide de démarrage', 'IN_PROGRESS', alice, bob),
           (demo_project, 3, 'Relire le parcours de connexion', 'REVIEW', alice, bob),
           (demo_project, 4, 'Préparer le tableau', 'DONE', alice, alice);
END $$;
