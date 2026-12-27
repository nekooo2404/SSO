# QTS Operational SLA 99.9% — Encrypted 3-2-1 Backup, DR & Alerting Runbook

## Components
- `backup-sso-and-qsystem.sh`: Daily encrypted backup (`AES-256-CBC + PBKDF2`, SHA-256 manifest) of `sso-postgres`, `qsystem-postgres`, and `sso-vault` Raft data with 14-day local rotation + WireGuard off-site sync to `103.75.185.136` (`10.0.0.1`) + optional S3/Cloudflare R2 sync.
- `restore-backup.sh`: 1-command SHA-256 verification, decryption, `--dry-run` drill, and `--execute` database recovery.
- `health-watchdog.sh`: 5-minute live SLA probe against `https://sso.qtsgroup.vn/api/v1/public/trust-status`, `https://qsystem.is-local.org/login`, and Docker container health with deduplicated Telegram alerts.

## Enabling Telegram Incident Alerts
Add the following variables to `/home/dev/SSO/infra/docker/.env` on `192.168.1.101`:
```env
ALERT_TELEGRAM_BOT_TOKEN=<your-bot-token>
ALERT_TELEGRAM_CHAT_ID=<your-chat-or-group-id>
ALERT_TELEGRAM_DAILY_BACKUP_OK=true
```

## Verifying Disaster Recovery (Dry Run)
```bash
/home/dev/SSO/infra/ops/restore-backup.sh $(ls -t /home/dev/qts-backups/qts-backup-*.tar.gz.enc | head -n 1) --dry-run
```
