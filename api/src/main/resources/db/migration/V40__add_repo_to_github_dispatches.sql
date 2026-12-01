-- Issue #560: the repository a job was dispatched to. Cancel targets it, so editing
-- the repo of a destination with jobs in flight cannot redirect the cancel to the new repo.
-- Nullable: rows dispatched before this migration have no recorded repo and keep
-- falling back to the repo of the destination.
ALTER TABLE github_dispatches
    ADD COLUMN repo VARCHAR(255);
