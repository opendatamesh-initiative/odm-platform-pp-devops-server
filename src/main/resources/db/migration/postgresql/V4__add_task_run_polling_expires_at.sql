-- When DevOps's polling of a full-control task's run expires. While it is in the future, a DevOps instance is
-- polling the run and will record its outcome. Cancel reads it to tell a polled run from one nobody polls any
-- more (restart, failed poller, another instance), whatever instance serves the cancel.
alter table activities_tasks add column if not exists run_polling_expires_at timestamp;
