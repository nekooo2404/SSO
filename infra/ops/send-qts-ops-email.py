#!/usr/bin/env python3
"""
QTS Enterprise SSO — Branded Vietnamese HTML Ops Email Sender.
Sends multipart/alternative (UTF-8 plain text + responsive QTS corporate HTML email with logo)
via commercial SMTP (port 465 SSL or 587 STARTTLS).
"""

from __future__ import annotations

import argparse
import html
import os
import smtplib
import sys
from datetime import datetime, timedelta, timezone
from email.message import EmailMessage
from pathlib import Path

VN_TZ = timezone(timedelta(hours=7))

SEVERITY_STYLES = {
    "critical": {
        "pill_bg": "#fef2f2",
        "pill_border": "#fecaca",
        "pill_text": "#b91c1c",
        "dot": "#dc2626",
        "badge": "CẢNH BÁO SỰ CỐ",
        "accent": "#dc2626",
    },
    "warning": {
        "pill_bg": "#fffbeb",
        "pill_border": "#fde68a",
        "pill_text": "#b45309",
        "dot": "#d97706",
        "badge": "CẦN LƯU Ý",
        "accent": "#d97706",
    },
    "resolved": {
        "pill_bg": "#ecfdf5",
        "pill_border": "#a7f3d0",
        "pill_text": "#047857",
        "dot": "#10b981",
        "badge": "ĐÃ KHÔI PHỤC ỔN ĐỊNH",
        "accent": "#059669",
    },
    "backup_ok": {
        "pill_bg": "#eff6ff",
        "pill_border": "#bfdbfe",
        "pill_text": "#1d4ed8",
        "dot": "#2563eb",
        "badge": "SAO LƯU HOÀN TẤT",
        "accent": "#1d4ed8",
    },
    "info": {
        "pill_bg": "#eff6ff",
        "pill_border": "#bfdbfe",
        "pill_text": "#1d4ed8",
        "dot": "#2563eb",
        "badge": "THÔNG BÁO VẬN HÀNH",
        "accent": "#1d4ed8",
    },
}


def format_vn_now() -> str:
    return datetime.now(VN_TZ).strftime("%H:%M:%S · %d/%m/%Y (GMT+7)")


def build_html(
    *,
    severity: str,
    title: str,
    summary: str,
    details: list[tuple[str, str]],
    cta_url: str,
    cta_label: str,
    logo_url: str,
    portal_url: str,
) -> str:
    st = SEVERITY_STYLES.get(severity, SEVERITY_STYLES["info"])
    e_title = html.escape(title)
    e_summary = html.escape(summary).replace("\n", "<br>")
    e_cta_url = html.escape(cta_url, quote=True)
    e_cta_label = html.escape(cta_label)
    e_logo_url = html.escape(logo_url, quote=True)
    e_portal_url = html.escape(portal_url, quote=True)

    rows_html = ""
    for idx, (label, value) in enumerate(details):
        border_top = "border-top:1px solid #e2e8f0;" if idx > 0 else ""
        rows_html += (
            f'<tr>'
            f'<td style="{border_top}padding:11px 14px;width:36%;font-size:13px;font-weight:600;color:#475569;vertical-align:top;">'
            f'{html.escape(label)}</td>'
            f'<td style="{border_top}padding:11px 14px;font-size:13px;color:#0f172a;line-height:1.55;word-break:break-word;vertical-align:top;">'
            f'{html.escape(value)}</td>'
            f'</tr>'
        )

    return f"""<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>{e_title}</title>
</head>
<body style="margin:0;padding:0;background-color:#eef2f7;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,'Helvetica Neue',Arial,sans-serif;color:#0f172a;-webkit-font-smoothing:antialiased;">
  <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="background-color:#eef2f7;padding:32px 16px;">
    <tr>
      <td align="center">
        <table role="presentation" width="600" cellspacing="0" cellpadding="0" border="0" style="width:100%;max-width:600px;background-color:#ffffff;border-radius:16px;overflow:hidden;border:1px solid #dbe3ee;box-shadow:0 12px 32px rgba(15,23,42,0.08);">
          <!-- Top accent line -->
          <tr>
            <td style="height:4px;background-color:{st['accent']};font-size:0;line-height:0;">&nbsp;</td>
          </tr>
          <!-- Executive QTS Brand Header -->
          <tr>
            <td style="background-color:#0b1528;background-image:linear-gradient(135deg,#0b1528 0%,#162a4f 100%);padding:24px 28px;">
              <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0">
                <tr>
                  <td width="48" valign="middle" style="padding-right:14px;">
                    <img src="{e_logo_url}" alt="QTS Group" width="42" height="42" style="display:block;width:42px;height:42px;border:0;outline:none;">
                  </td>
                  <td valign="middle">
                    <div style="font-size:17px;font-weight:700;letter-spacing:-0.01em;color:#ffffff;line-height:1.25;">QTS Enterprise SSO</div>
                    <div style="font-size:12px;color:#cbd5e1;margin-top:3px;">Trung tâm Giám sát &amp; Vận hành Bảo mật 24/7</div>
                  </td>
                </tr>
              </table>
            </td>
          </tr>

          <!-- Main Body -->
          <tr>
            <td style="padding:28px 28px 24px 28px;">
              <!-- Status Pill -->
              <table role="presentation" cellspacing="0" cellpadding="0" border="0" style="margin-bottom:16px;">
                <tr>
                  <td style="background-color:{st['pill_bg']};border:1px solid {st['pill_border']};border-radius:999px;padding:5px 12px;font-size:11px;font-weight:700;letter-spacing:0.04em;color:{st['pill_text']};">
                    <span style="display:inline-block;width:7px;height:7px;border-radius:50%;background-color:{st['dot']};vertical-align:middle;margin-right:6px;"></span>
                    {st['badge']}
                  </td>
                </tr>
              </table>

              <h1 style="margin:0 0 10px 0;font-size:21px;font-weight:700;line-height:1.35;letter-spacing:-0.02em;color:#0f172a;">
                {e_title}
              </h1>

              <p style="margin:0 0 22px 0;font-size:14px;line-height:1.65;color:#334155;">
                {e_summary}
              </p>

              <!-- Details Table -->
              <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="background-color:#f8fafc;border:1px solid #e2e8f0;border-radius:12px;border-collapse:separate;overflow:hidden;margin-bottom:24px;">
                {rows_html}
              </table>

              <!-- Primary CTA -->
              <table role="presentation" cellspacing="0" cellpadding="0" border="0">
                <tr>
                  <td style="border-radius:10px;background-color:#1d4ed8;">
                    <a href="{e_cta_url}" target="_blank" rel="noopener noreferrer" style="display:inline-block;padding:12px 22px;font-size:14px;font-weight:600;color:#ffffff;text-decoration:none;border-radius:10px;">
                      {e_cta_label} &rarr;
                    </a>
                  </td>
                </tr>
              </table>
            </td>
          </tr>

          <!-- Footer -->
          <tr>
            <td style="background-color:#f8fafc;border-top:1px solid #e2e8f0;padding:18px 28px;">
              <div style="font-size:12px;font-weight:600;color:#334155;margin-bottom:4px;">
                Công ty Cổ phần Tập đoàn QTS (QTS Group)
              </div>
              <div style="font-size:11.5px;line-height:1.6;color:#64748b;">
                Cổng định danh tập trung: <a href="{e_portal_url}" style="color:#1d4ed8;text-decoration:none;">{e_portal_url}</a><br>
                Email được gửi tự động từ hệ thống giám sát nội bộ. Vui lòng không trả lời trực tiếp email này.
              </div>
            </td>
          </tr>
        </table>
      </td>
    </tr>
  </table>
</body>
</html>
"""


def _load_default_env() -> None:
    env_path = Path(os.environ.get("SSO_ENV_FILE", str(Path(__file__).resolve().parents[1] / "docker" / ".env")))
    if not env_path.is_file():
        return
    for raw in env_path.read_text(encoding="utf-8", errors="ignore").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        k = k.strip()
        v = v.strip()
        if len(v) >= 2 and v[0] == v[-1] and v[0] in ("'", '"'):
            v = v[1:-1]
        if k:
            os.environ.setdefault(k, v)


def main() -> int:
    _load_default_env()
    parser = argparse.ArgumentParser(description="Send branded Vietnamese QTS Ops HTML email")
    parser.add_argument("--severity", default="info", choices=list(SEVERITY_STYLES.keys()))
    parser.add_argument("--subject", required=True)
    parser.add_argument("--title", required=True)
    parser.add_argument("--summary", required=True)
    parser.add_argument("--detail", action="append", default=[], help="Key=Value pair (repeatable)")
    parser.add_argument("--cta-url", default="https://sso.qtsgroup.vn/trust")
    parser.add_argument("--cta-label", default="Xem trạng thái hệ thống")
    parser.add_argument("--to", default=os.environ.get("ALERT_EMAIL_TO", ""))
    args = parser.parse_args()

    host = os.environ.get("SSO_REALM_SMTP_HOST", "").strip()
    port = int(os.environ.get("SSO_REALM_SMTP_PORT", "465"))
    user = os.environ.get("SSO_REALM_SMTP_USER", "").strip()
    pw = os.environ.get("SSO_REALM_SMTP_PASSWORD", "").strip()
    sender = os.environ.get("SSO_REALM_SMTP_FROM", user).strip() or user
    rcpts = [r.strip() for r in args.to.split(",") if r.strip()]

    if not (host and user and pw and rcpts):
        print("SKIP: SMTP or ALERT_EMAIL_TO not configured.", file=sys.stderr)
        return 0

    portal_domain = os.environ.get("SSO_PUBLIC_DOMAIN", "sso.qtsgroup.vn").strip()
    portal_url = f"https://{portal_domain}"
    logo_url = f"{portal_url}/qts-logo.png"

    details: list[tuple[str, str]] = [("Thời gian ghi nhận", format_vn_now())]
    for item in args.detail:
        if "=" in item:
            k, v = item.split("=", 1)
            details.append((k.strip(), v.strip()))

    plain_lines = [
        f"QTS Enterprise SSO — {args.title}",
        "",
        args.summary,
        "",
        *[f"- {k}: {v}" for k, v in details],
        "",
        f"{args.cta_label}: {args.cta_url}",
        "",
        f"Công ty Cổ phần Tập đoàn QTS (QTS Group) · {portal_url}",
    ]

    html_body = build_html(
        severity=args.severity,
        title=args.title,
        summary=args.summary,
        details=details,
        cta_url=args.cta_url,
        cta_label=args.cta_label,
        logo_url=logo_url,
        portal_url=portal_url,
    )

    msg = EmailMessage()
    msg["From"] = f"QTS Enterprise SSO <{sender}>"
    msg["To"] = ", ".join(rcpts)
    msg["Subject"] = args.subject
    msg.set_content("\n".join(plain_lines), subtype="plain", charset="utf-8")
    msg.add_alternative(html_body, subtype="html", charset="utf-8")

    if port == 465:
        with smtplib.SMTP_SSL(host, port, timeout=15) as smtp:
            smtp.login(user, pw)
            smtp.send_message(msg)
    else:
        with smtplib.SMTP(host, port, timeout=15) as smtp:
            smtp.starttls()
            smtp.login(user, pw)
            smtp.send_message(msg)

    print(f"QTS_OPS_EMAIL_SENT to={','.join(rcpts)} severity={args.severity}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
