English | [简体中文](pass37-risk-status-design_ZH.md)

# Pass 37 design proposal: live module-install risk status

**B3 scope decision · 2027-01-01.** The owner limited this milestone to final outcomes.
The Manager can report scanner availability and the final result. Live warnings, scan
progress and a countdown are outside this milestone. An unknown result remains unknown.

The five design questions below belong to a deferred proposal. This decision leaves
existing safeguards unchanged. Physical confirmation and production behavior still
need [separate verification](pass39-release-acceptance.md).

<details>
<summary>Show the deferred Pass 37–38 design and historical tests</summary>

Status: **provisional draft for owner approval; production contract not implemented.** No design approval is recorded. This is an L-level cross-layer contract because it adds native-to-Manager status data and timing semantics. The privileged install gate, match rules, denials, physical confirmation requirement, the existing 5 s timeout, access policy, kernel code and injection stay unchanged.

The Manager-only tracker, dialog and render-timing simulation described here are **provisional review code**. They are not wired to production reads, writes, `srmd`, `ksud`, the shell gateway, `ManagerRepository`, `ManagerController` or `ModulesScreen`. Production behavior remains the Pass 37 behavior: scanner switch and final-result classification only.

## Approval state and exact decisions needing owner approval

**No design approval is recorded.** This Pass 38 follow-up grants no approval for the production contract and authorizes no device change. The following five decisions are quoted from the current draft before this review. Each decision then lists alternatives, a recommendation, the user-visible consequence and the exact approval needed.

> 1. **Status record contract.** `srmd` writes `<db>/risk-status.json` (atomic replace, mode `0644`) at the existing gate transitions, with the fields in the table below. This adds a native-to-Manager data contract. No new privileged operation, grant, kernel change or bypass is added.

- **Alternatives:** (a) one read-only record with the existing fields; (b) the same record with a session id, a confirmation timestamp and strict bounds (recommended); (c) a record that contains a bounded queue list (adds more contract surface and is not recommended for version 1).
- **Recommendation:** use one read-only record and add `session_id` and optional `confirmed_elapsed_ms`. Cap the record at 8 KiB and bound strings (for example 128 bytes for ids, 512 bytes for item/reason). Reject a record from another `session_id` as unknown. One record describes one active request; a Manager queue stays prototype-only unless the owner also approves a queue list.
- **User-visible consequence:** the Manager can reject a record from before a reboot or an older daemon session. It can also preserve a real on-time confirmation when the final result arrives after the deadline. Missing, oversized or malformed records show "Risk status unavailable"; they never show safe, scanned or approved.
- **Exact approval needed:** approve the path, mode `0644`, atomic replace, the field list including `session_id` and `confirmed_elapsed_ms`, the size/string limits, and one active record only. The approval must state that no new privileged operation, grant, kernel change or bypass is added.

> 2. **Timing model.** Choose one model under "Prompt visibility proof": acknowledgement-gated start (new field/operation; proves visibility before expiry but changes when the 5 s timeout starts) or minimal park-start (keeps the current 5 s window; a slow or backgrounded Manager can miss it and then sees expired).

- **Alternatives:** (a) keep the existing 5 s park-start deadline (recommended baseline); (b) add a bounded render grace of at most 1,000 ms after a first-frame record (simulated separately only); (c) start the 5 s window only after an acknowledgement (rejected for this review because it changes the timeout start and a render acknowledgement is not proof that a person saw or accepted the warning).
- **Recommendation:** keep the existing 5,000 ms deadline from `srmd` park start. Add no production render-acknowledgement operation in version 1. Simulate the bounded grace only as a separate review model.
- **User-visible consequence:** with the recommended baseline, the maximum total wait is 5,000 ms. If the first frame appears at 1,200 ms, at most 3,800 ms remain; the lost 1,200 ms is recorded. The countdown rounds down, so this frame shows `0:03`, not `0:04`. If the first event arrives at or after 5,000 ms, no prompt opens and no timer restarts; the window is shown as closed and the final outcome stays unknown until a valid result arrives. If no frame appears, the backend window still closes at 5,000 ms. The simulated grace model is separate: it adds at most 1,000 ms, gives at most 6,000 ms total wait and 4,800 ms after a 1,200 ms frame; with no frame it adds no grace and still closes at 5,000 ms. A render acknowledgement grants display time only. It is never consent, never approval and never proof of human viewing.
- **Exact approval needed:** approve the 5,000 ms park-start baseline and confirm that no production acknowledgement field or operation is added. If the owner later selects the grace model, approve separately: the first-frame field or operation, the 1,000 ms cap, the exact extension formula, the 6,000 ms maximum total wait, the 5,000 ms no-frame close, and the rule that an acknowledgement never counts as consent.

> 3. **Manager read path.** Manager reads the record through the existing shell gateway. It never writes the record and never decides the install outcome. The exact read command and polling interval are Manager-side work; the backend remains authoritative.

- **Alternatives:** (a) read through the existing shell gateway with a bounded read-only command while an install is in flight and the app is visible (recommended); (b) add a streaming or second privileged channel (changes the interface and is not recommended); (c) poll in the background (rejected: wastes resources and can act after the window).
- **Recommendation:** use a read-only bounded read through the existing shell gateway. Poll only while an install is active and the app is resumed. Stop reads when hidden, stop on a final result, expiry or unknown, and refresh once immediately on return. The interval is Manager-side implementation work; 200 ms is a suitable starting value for measurement. The Manager never writes the record or decides the outcome.
- **User-visible consequence:** the first visible frame may appear later than `srmd` park start (for example at 1,200 ms), so the user sees only the time that remains. A first read at or after the deadline shows a closed window, not a prompt. Returning from background refreshes the original deadline; it never starts a new timer. A host replay cannot prove that a live read can run concurrently with the blocking install call; that dependency remains unverified until measured independently.
- **Exact approval needed:** approve read-only access through the existing shell gateway with no write and no new privilege. The polling interval and read command remain Manager-side details and do not change backend authority. If a streaming channel is required later, that is a separate interface approval.

> 4. **Active item, queue and stale events.** The Manager keeps at most two pending items keyed by `request_id`; the earliest pending item is active; late events for another `request_id`, or non-terminal events after a terminal phase, are ignored; expiry is computed from the authoritative deadline, never from a local tap or final result.

- **Alternatives:** (a) keep the draft two-item Manager queue; (b) show one unambiguous active item in version 1 and keep the two-item queue as a transfer-safety prototype test (recommended); (c) accept late events from older ids and infer a queue from one record (rejected: one record cannot identify queued items or prove ordering).
- **Recommendation:** one active item in version 1. Keep the prototype two-item test to prove that a delayed result, reason or countdown from the first item never transfers to the second. Require the exact 5 s deadline (`started_elapsed_ms + 5000`). Use a half-open response window: `[started, deadline)`. A confirmation at 4,999 ms is on time; 5,000 ms and 5,001 ms are closed and never approved. A recorded `confirmed_elapsed_ms` below the deadline proves an on-time confirmation even if the result arrives at 5,400 ms. Report completion only when the final result establishes it (`complete_confirmed` with a verified on-time confirmation); a confirmation-only record keeps the outcome unknown. A stale scan (older than 30,000 ms), a prior `session_id`, a missing field, an invalid deadline or a malformed record clears the prompt and shows unknown. Never infer safety or success.
- **User-visible consequence:** the prompt shows only the active item's own reason and countdown. A late event from another item cannot replace it or reopen a prompt. A first event after the deadline shows "Confirmation window closed" with the outcome unknown, not a final expiry. A late-delivered on-time confirmation is preserved, and completion appears only after a result establishes it. Invalid or stale data clears the prompt and shows unavailable with no confirmation control.
- **Exact approval needed:** approve one active item for version 1 and no queue in the production contract, or explicitly approve a bounded queue record if two queued items must be visible in production. Approve the exact deadline formula, the half-open boundary, the `confirmed_elapsed_ms` rule, the 30,000 ms stale-scan limit, and session invalidation.

> 5. **Unavailable and error display.** A missing, unreadable, malformed or unsupported-version record renders as unknown. Unknown never means scanned, safe or approved, and offers no confirmation control.

- **Alternatives:** (a) show unknown with no countdown and no confirmation control (recommended); (b) show the old prompt or guessed scanned state (rejected); (c) show a final expiry immediately when the deadline passes without a valid result (rejected: the response window can close before the final outcome is known).
- **Recommendation:** render unknown for missing, unreadable, malformed, unsupported-version, wrong-session, stale-scan, missing-field and invalid-deadline records. Render "Confirmation window closed" with the outcome unknown when the response window closes without a valid final result, or "Confirmation recorded" when only an on-time confirmation exists. Show a final outcome only for a valid terminal record. Unknown says risk status is unavailable and that the package must not be assumed scanned or safe. Neither unknown nor a closed window offers a countdown or confirmation action.
- **User-visible consequence:** the prompt, item, reason and countdown disappear on invalid data. The user sees unavailable or closed-window text and only a Close action. No tap can confirm an install. A closed window is distinct from a final expired result. A valid later result can replace the closed-window text. Unknown never labels the package safe or approved.
- **Exact approval needed:** approve the mapping of every error case to unknown, the non-final "window closed" display with outcome unknown, the absence of any fallback confirmation or timer, and the rule that a valid final result is required before showing a final outcome. No automatic retry or record write is approved.

Until approval, the live prompt and countdown gap stays open in `KNOWN_ISSUES.md` and `docs/PARITY_MATRIX.md`. The production contract, privileged execution, access policy, kernel and injection are unchanged.

## Problem

`srmd` currently scans the ZIP, blocks High/Extreme rules or enters the 5 s Volume Down wait inside one request (`risk_gate_zip`). `srm` and the Manager receive only the final `OK` or `ERR` line after the wait ends. The Manager cannot show the prompt while the request is pending, cannot read the authoritative deadline, and cannot distinguish scan-in-progress or waiting-for-confirmation from a transport stall.

Pass 37 adds only what the current contract can prove: the actual scanner switch, structural review that never calls an unscanned package safe, and final outcome classification. Scanner status and the final result cannot prove that a person saw a prompt during the 5 s window. Only the separate evidence rows below can address that question.

## Proposed contract (requires approval)

Add a read-only status record written by `srmd` at each existing gate transition. The install decision still comes from the current code; no new privileged operation, grant, kernel change or bypass is added.

Record path: `<db>/risk-status.json` (atomic replace, mode `0644`, maximum 8 KiB). One record describes one active or most recent request. Queued requests are serialized by the existing request queue and carry distinct `request_id` values; a second queued item is not inferred from one record.

Proposed fields:

| Field | Meaning |
| --- | --- |
| `version` | Contract version, initially `1`. |
| `session_id` | Daemon or boot session id. A record from another session is unknown. |
| `request_id` | Unique request id; late records from another id are ignored. |
| `item` | Archive path or module id shown to the user. |
| `phase` | `scanning`, `waiting_confirmation`, `blocked`, `expired`, `cancelled`, `failed`, `complete` or `complete_confirmed`. |
| `severity`, `reason` | Scanner match that caused a pause or block; empty when none. |
| `started_elapsed_ms` | `SystemClock.elapsedRealtime()` when the gate began. |
| `deadline_elapsed_ms` | Authoritative deadline, exactly `started_elapsed_ms + timeout_ms` for waiting and confirmed phases. |
| `timeout_ms` | Confirmation window, currently exactly `5000`. |
| `confirmed` | True only after the real Volume Down read succeeds. |
| `confirmed_elapsed_ms` | Monotonic time of the real Volume Down read when `confirmed` is true. Required to verify an on-time confirmation delivered with a late result. |

Manager reads this record through the existing shell gateway. It never writes the record and never decides the outcome.

### Response window versus final outcome

- **Window open:** `waiting_confirmation` with `started_elapsed_ms <= now < deadline_elapsed_ms`, and no verified on-time confirmation. `scanning` is pending while its age is at most 30,000 ms.
- **On-time confirmation:** `confirmed` is true and `confirmed_elapsed_ms` is in `[started_elapsed_ms, deadline_elapsed_ms)`. The window is closed and the outcome remains unknown until a valid final result arrives. Completion is reported only when the final result is `complete_confirmed` and its confirmation is on time.
- **Window closed without on-time confirmation:** `now >= deadline_elapsed_ms`, or a confirmation timestamp at or after the deadline. No actionable prompt, no restarted timer, and the final outcome remains unknown until a valid result arrives.
- **Final outcome:** `blocked`, `expired`, `cancelled`, `failed`, `complete`, or `complete_confirmed` with a verified on-time confirmation. A final phase replaces the prompt or closed window and never turns into a confirmation control.
- **Expired by time:** a final `expired` result says the install stopped. A time-only closed window does not claim that the final outcome is known.
- **Unknown:** missing record, unreadable status, malformed record, unsupported `version`, wrong `session_id`, missing `request_id`/`item`/`phase`, missing `confirmed_elapsed_ms` when `confirmed` is true, invalid deadline, a stale scan, or a future start time. Unknown is shown as "Risk status unavailable; do not assume this package was scanned or safe". It is never scanned, safe or approved. Existing review blocks and scanner denials still apply.

### Active item, expiry and late events

- The UI identifies the active request only by `request_id`. The record's `item`, `severity` and `reason` are shown for that active request.
- The countdown is computed only as `deadline_elapsed_ms - now` from `srmd` using `SystemClock.elapsedRealtime()`. The UI never starts a timer on tap or after a final result. The remaining time is clamped at zero and displayed rounded down to whole seconds.
- On rotation, background return or re-open, the Manager re-reads the record and recomputes the remaining time against the same stored deadline. Recreation never resets the deadline or extends the window.
- In the provisional model, the tracker holds at most two pending items to test transfer safety. The first pending item is active; the second queued item does not replace it. Late events for a superseded request are ignored and never transfer their result, reason or countdown to another item. Replaying the same snapshot is idempotent: an item dropped because the prototype queue was full stays ignored and cannot resurface after capacity frees. Production version 1 recommends one active item only.
- Out-of-order handling: an event for another `request_id` is ignored. For the same `request_id`, once a terminal phase or a closed window is reached, late `scanning`/`waiting_confirmation` events cannot reopen a prompt. A late `confirmed` cannot override a closed window at or after 5,000 ms. A `blocked` record offers no confirmation control.
- `complete_confirmed` is shown only when the result establishes both completion and an on-time confirmation. `complete_confirmed` with a late or missing confirmation never becomes completion.
- The existing `srmd` audit lines and the exact 5 s timeout remain authoritative.

### UI when status is unavailable

When the record is absent or cannot be parsed, the prompt shows the localized unknown state. It shows no countdown, no guessed phase, no scanned/safe label and no confirmation or approval control. The package review still shows structural risks, blocking reasons and the scanner switch; the install still goes through the existing backend gate.

## Timing table and render grace simulation

Baseline is the recommended model. The grace model is simulated separately and is not implemented in production.

| Model | Maximum total wait | First frame at 1,200 ms | User time after first frame | No frame shown | Deadline change |
| --- | --- | --- | --- | --- | --- |
| Baseline 5 s park-start (recommended) | 5,000 ms | Deadline 5,000 ms; remaining 3,800 ms; lost 1,200 ms; countdown shows `0:03` | 3,800 ms | Window closes at 5,000 ms; no prompt; outcome unknown until a valid result | None; existing deadline kept |
| Bounded render grace, cap 1,000 ms (simulated only) | 6,000 ms | Effective deadline 6,000 ms; remaining 4,800 ms; lost 1,200 ms; unrecovered 200 ms; countdown shows `0:04` | 4,800 ms | Grace is 0; window closes at 5,000 ms; no prompt; outcome unknown until a valid result | Extends the deadline by `min(render_delay, 1000 ms)` only when the first frame is before the deadline |

The grace formula is `effective_deadline = deadline + min(max(0, first_frame - started), 1000)` only for `first_frame < deadline`; otherwise the grace is 0. A first frame at 4,999 ms gets 1,001 ms remaining under the grace model and 1 ms under the baseline. A first frame at or after 5,000 ms gets no grace. The maximum total wait is 5,000 ms for the baseline and 6,000 ms for the grace model. In both models a render acknowledgement is only a timing signal: it cannot prove that a person saw the warning, and it never counts as consent.

## State machine and invariants

This diagram is the provisional Manager view. The backend gate and its states are unchanged.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Pending: valid scanning or waiting record
    Pending --> Pending: queued item or duplicate active record
    Pending --> WindowClosed: deadline reached without on-time confirmation
    Pending --> ConfirmedWindowClosed: on-time confirmation, no final result
    Pending --> Outcome: valid final result
    WindowClosed --> Outcome: valid final result
    ConfirmedWindowClosed --> Outcome: valid completion or other final result
    WindowClosed --> Unknown: stale, prior session, invalid or malformed record
    ConfirmedWindowClosed --> Unknown: stale, prior session, invalid or malformed record
    Pending --> Unknown: stale, prior session, invalid or malformed record
    Outcome --> Unknown: invalid later record
    Unknown --> Pending: fresh valid pending record
    Unknown --> Outcome: fresh valid final result
    Outcome --> [*]
```

Invariants:

- A first event at or after the deadline never becomes actionable and never starts a new timer.
- The response window and the final outcome are separate. A closed window is not a final expiry.
- A verified on-time confirmation is kept when the final result arrives after the deadline. Completion is shown only when the result establishes it.
- Late or superseded events never transfer result, reason or countdown to another item.
- Invalid, stale, prior-session or malformed data shows unknown and never approval.
- No Manager control confirms an install; physical Volume Down remains inside the backend gate.

## Four separate evidence rows

| Evidence row | What it can show | Current status |
| --- | --- | --- |
| Simulated UI timing | API 33 Robolectric Compose screen and provisional tracker with an inert event source and fake clock: first frame at 1,200 ms with deadline 5,000 ms, first event at/after deadline, confirmation at 4,900 ms delivered at 5,400 ms, confirmation boundary at 4,999/5,000/5,001 ms, two queued items with a delayed first event, stale scan, prior session, missing fields, invalid deadline, malformed record, blocked item, background/rotation/process recreation, no extension, no replay and no confirmation control. Also a separate pure timing simulation for the 1,000 ms render grace. | Host-tested in this pass; does not prove live delivery, concurrency, real visibility or physical confirmation. |
| Live delivery | A real `srmd` status record reaches the Manager prompt before expiry and the Manager can read it while the blocking install call is active. | Open/unverified; needs design approval, implementation, and independent measurement of concurrent live reads. A host replay cannot prove concurrent live reads. |
| CLI timing | `srm`/`ksud` install returns blocked/expired/confirmed within the authoritative 5 s window. | Unverified on device; native code and CLI behavior are unchanged and were not rerun. |
| Physical confirmation | A person sees the prompt and presses Volume Down before expiry; no input expires; a blocked item offers no confirmation. | Unverified; no device changes authorized. The device observation checklist is prepared separately. |

## Current Pass 38 verification boundary

- Production Manager behavior is unchanged from Pass 37: it shows the scanner switch and final outcome only and states that the prompt/timeout happen inside the backend call. No `srmd`, `ksud`, access policy, kernel or injection code was changed.
- Provisional Manager-only review code: `app/src/main/kotlin/com/srm/manager/data/RiskStatusPrompt.kt` (pending/window-closed/outcome model, provisional two-item queue, fake clock, render-timing simulation) and `app/src/main/kotlin/com/srm/manager/ui/RiskStatusPromptDialog.kt` (localized prompt/closed-window/outcome UI). They are not referenced by `ManagerRepository`, `ManagerController` or `ModulesScreen`, do not read `<db>/risk-status.json`, and run only in host tests with inert events and a fake clock. They do not grant approval for the cross-layer contract.
- Cold/warm shortcut navigation, cancelled unlock, duplicate intents, user-pin preservation, launcher limits, update-review cancellation/stale selection/conflict/rotation/double tap, settings recovery, both languages and large text are host-tested under API 33 Robolectric. They do not prove real launcher, real credentials, TalkBack, physical process loss or device recovery.
- Final local Pass 38 host run: 506 JVM/Robolectric tests in 77 suites (0 failures/errors/skips), 96 required methods once, lint 0 errors / 70 warnings / 9 hints, `:app:compileReleaseKotlin` passes, current report checker PASS, `--profile pass34` PASS on the current report as a subset, and `tools/test_report_check.py` 20 tests pass including the historical 403/62/56 fixture passing pass34 and failing current. The reported baseline was 453 tests / 69 suites / 68 required methods / 19 Python tests. Host results do not prove live delivery, concurrent live reads or physical confirmation.
- See `KNOWN_ISSUES.md` and `docs/DEVICE_VALIDATION_CHECKLIST.md` for the recorded host results and the open device checklist.

## Files affected when approved

- `srm/src/srmd.c`, `srm/src/risk.c`: status record transitions only; no change to match rules, denials, Volume Down read or timeout. The recommended timing model keeps the existing 5 s deadline.
- `app/src/main/kotlin/com/srm/manager/data/ManagerRepository.kt`, `ManagerController.kt`: read status through the existing shell gateway and expose a state model.
- `app/src/main/kotlin/com/srm/manager/ui/ManagerApp.kt`: wire the live prompt and result states into Modules after approval.
- `app/src/main/kotlin/com/srm/manager/data/RiskStatusPrompt.kt`, `app/src/main/kotlin/com/srm/manager/ui/RiskStatusPromptDialog.kt`: provisional review code; remain unwired.
- Tests: fake-clock prompt tests with late results, rotation/background/recreation, two queued items, missing events, blocked no-confirm and closed-window behavior. CLI timing and physical Volume Down are recorded separately from host tests.

## Current Pass 37 boundary

Until approval, Manager shows the scanner switch and the final outcome only, and states that the prompt/timeout happen inside the backend call. The live prompt and remaining-time gap stays open in `KNOWN_ISSUES.md` and `docs/PARITY_MATRIX.md`.

</details>
