-- #725 PR-5b: catalog data frozen per component at dispatch, for a component that declares its own stack whose
-- grading profile differs from the job's own. A component with no entry here reuses the job's own tool_snapshot.
ALTER TABLE grading_job ADD COLUMN component_tool_snapshots jsonb;
