# Redacted incident timeline: unexpected `com.termux` grant on 2026-12-21

Scope: SM-G986U1, Android 13, serial R5CN102RCQZ, Android user 0, build 37
(`0.1 (37)`), Jailbreak Mode. This note preserves the original evidence and
separates established facts from unknown attribution. It is redacted: no
credentials, session tokens or unrelated app data are included.

## Sources

- `71-termux-revoke.txt`: gateway revoke reply, policy snapshot and nearby audit
  lines after the revoke.
- `FINDINGS-pass2.md`, `FINDINGS-pass3.md`, `FINDINGS-pass5.md` and
  `FINDINGS-pass9.md`: historical observations. Original screenshots and
  transcripts in this directory are unchanged.
- Audit line numbers refer to the device `audit.log` as captured during pass 3.
  The device log is maintained by `srmd`; Manager only reads a `tail -n 200`
  window and does not modify the log.

## Timeline (UTC; local time is UTC+8 on the device)

| Time (UTC) | Evidence | Event | Actor / source | Confirmation record | Observed outcome |
| --- | --- | --- | --- | --- | --- |
| Before 03:14:52Z | Pass 2/3 findings | Picker had shown Termux (`com.termux`, uid 10414) with shared-UID package `com.termux.gui`; validation commands issued no Allow action at that time. | UI state only; validation automation history has no `adb` tap between 21:08 and 21:16 local. | No confirmation record for a Termux grant. | No Termux allow rule existed before this event. |
| 03:14:52Z | Audit line 8318: `uid=2000 pid=18265 op=grant decision=allow com.termux via=root-delegation` | A grant decision was recorded for `com.termux`. | Peer UID 2000, PID 18265; source label `via=root-delegation`. **The human actor is unknown.** PID ownership and whether a person, the Manager UI, or another uid-2000 path initiated it cannot be established from this line. | **Unknown.** The device audit format has no Manager operation ID, user identity, intent/confirmation field or UI action label. Do not infer that Cancel caused this event. | Policy contained a rule for uid 10414 (`com.termux`); this is policy state, not proof that an app request succeeded. |
| 03:20:03Z | Audit line 8348 and `71-termux-revoke.txt`: `revoked uid=10414 rules=1 sessions_closed=0 via=root-delegation`; policy snapshot shows only `uid 10019 pkg in.hridayan.ashell allow` and `uid 2000 pkg com.phantomsu.app allow` | The unexpected Termux rule was manually revoked through the gateway. | Validation command using the gateway; recorded as uid 2000, `via=root-delegation`. | Manual operator action outside Manager UI; no Manager confirmation dialog. | One rule removed, zero sessions closed; policy returned to the two prior rules. |
| 05:51:31Z (later pass) | `FINDINGS-pass5.md` | A later Termux grant was explicitly user-authorized during a separate device pass. | User-authorized validation activity. | Separate from the 03:14:52Z event. | Later pass 9 records three rules including `uid 10414 pkg com.termux allow`. This later state does not explain or excuse the earlier event. |

## What the existing evidence establishes

- At 03:14:52Z a grant for `com.termux` was written by the uid-2000 path with
  the label `via=root-delegation`.
- The 03:20:03Z revoke removed exactly one uid-10414 rule and closed no session.
- No Manager confirmation record or operation identifier exists for the
  03:14:52Z event in the device audit format.
- The later explicit Termux authorization is a separate event.

## What the existing evidence cannot establish

- The human actor, intent, affected confirmation dialog or physical touch that
  produced line 8318.
- Whether the action came from the Manager UI, a stale callback, automation, or
  another uid-2000 client path. The original finding that no Allow action was
  issued by validation commands and that no `adb` tap existed at that time does
  **not** prove a cause and does not attribute the event to Cancel.
- Whether any app used the temporary rule successfully. Policy state alone is
  not evidence of a completed app root request.
- The backend audit log does not expose a stable cursor, gap markers, service
  restart markers, Manager operation ID or confirmation field. Audit coverage
  and retention cannot be proven from the 200-line tail alone.

## Pass-10 prevention and detection controls (separate from the open incident)

- Manager policy actions now require a transient review dialog with a
  non-secret operation ID, chosen action, scope and timestamp. Confirmation
  revalidates package identity, shared-UID scope, Android user 0, provider
  session, Manager actor UID, pending request ID and a 120-second review expiry.
  Double taps are blocked by a synchronous lock.
- Policy changes include pending requests, refused-app grant/deny, details
  deny/revoke, expired-grant revoke and undeny. Automatic Manager self-grant
  remains separate system bookkeeping.
- Local confirmation journal records action, scope at confirmation, actor
  (or `unknown`), session ID (or `unknown`), outcome status, timestamps and
  operation ID. It stores no credentials or tokens. Because the device audit
  log has no operation-ID field, correlation stops at local command exit
  status and the refreshed policy; it cannot identify a human actor.
- Audit UI labels explicit policy-change events separately from system
  bookkeeping and app requests, shows the 200-line tail coverage and states
  that confirmation correlation is unknown.
- `AuthorizationStatus` still does not claim app access success from a saved
  rule. Tests retain unknown/unverified status when no trustworthy event binds
  app, decision and session.

## Status

**Historical incident remains an open release blocker for attribution.** The
prevention and detection controls above reduce ambiguous writes and improve
visibility, but they do not retroactively identify the 03:14:52Z actor. The
original device evidence must not be deleted or rewritten.
