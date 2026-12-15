-- An alert can also carry an HTML version for email (the weekly summary does). The
-- plain text in message stays: Discord and text-only mail clients show that.
ALTER TABLE alert_events ADD COLUMN html text;
