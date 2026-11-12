ALTER TABLE issues ADD COLUMN due_date DATE, ADD COLUMN story_points INTEGER CHECK(story_points BETWEEN 0 AND 1000);
ALTER TABLE sprint_results ADD COLUMN story_points INTEGER CHECK(story_points BETWEEN 0 AND 1000);
