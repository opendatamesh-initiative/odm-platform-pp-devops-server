-- Until when a DevOps instance follows a full-control task's run and will record its outcome.
-- Cancel reads it to tell a followed run from one nobody follows any more (restart, failed follower,
-- another instance), whatever instance serves the cancel.
alter table activities_tasks add column if not exists follow_lease_until timestamp;
