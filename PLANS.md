# Feature Workflow and Implementation Plans

Use Markdown in the repository and native Codex sessions. Keep one directory per feature under `specs/<feature-name>/` and use the three templates below. Use stable IDs to link requirements, tasks, and verification evidence.

## Workflow

1. **Specification.** Draft `spec.md` with the problem, intended behavior, boundaries, and observable acceptance criteria. Link repository evidence and label assumptions and open questions.
2. **Requirements clarification.** Ask the requester to resolve questions that affect scope or acceptance. Update the spec with the answers and request explicit approval of that version. Record who approved it, when, and which version they approved. Silence and requests to revise a draft leave approval pending.
3. **Technical planning.** After spec approval, draft `plan.md` and derive `tasks.md`. Identify the files or components involved, implementation order, dependencies, and verification steps. Request explicit approval of the plan and record it in `plan.md`. Begin implementation only when both approvals are recorded.
4. **Implementation.** Follow the approved plan and update task status as work progresses. Pause affected work and obtain renewed approval before changing approved requirements or making material changes to the approved technical approach. Update the task list to match the approved documents.
5. **Testing.** Run the planned checks. Record the commands or manual steps, results, and any checks that could not run. Link evidence to the relevant acceptance criteria.
6. **Independent verification.** Have someone who did not implement the feature review the approved spec and plan, the diff, and the test evidence. Use a separate native Codex session or a human reviewer. The reviewer checks each acceptance criterion against the implementation and reruns relevant checks where possible. Record the reviewer, reviewed revision, and pass, fail, or blocked result in `tasks.md`. Resolve failures and have the reviewer recheck them. Keep verification pending if a reviewer or required check is unavailable.

## Plan rules

- Give each step a concrete outcome, likely files or components, and a check that shows when it is done.
- Order steps by dependency and map tasks to acceptance criteria. Include exact test commands or reproducible manual steps where available. If a command needs to be introduced, include that work in the plan.
- Record choices, constraints, and assumptions that affect implementation. Cover configuration changes, data migration, and recovery only where relevant.
- Refer to approvals by date and a stable revision reference, such as a Git commit or an explicit draft version. Link the approving message when available.

## `spec.md` template

```markdown
# <Feature> Specification

## Purpose and scope
<User need, expected behavior, and scope boundaries>

## Acceptance criteria
- AC-1. <Given a condition, describe an observable result.>

## Evidence, assumptions, and questions
- Evidence | <Repository paths or requester decisions>
- Assumptions | <Unverified expectations>
- Open questions | <Decisions needed before approval>

## Specification approval
- Status | Pending
- Approver, date, version, and evidence | <Fill in after approval>
```

## `plan.md` template

```markdown
# <Feature> Implementation Plan

## Approved specification
<Link to spec.md and identify the approved version>

## Technical approach
<Components and files, behavior changes, dependencies, and decisions>

## Implementation steps
1. <Change, location, dependencies, and completion check. Link AC IDs.>

## Verification
- AC-1 | <Test command or manual steps and expected result>

## Risks and recovery
<Applicable risks, open technical questions, and recovery steps>

## Plan approval
- Status | Pending
- Approver, date, version, and evidence | <Fill in after approval>
```

## `tasks.md` template

```markdown
# <Feature> Tasks

## Implementation
- [ ] T-1 | <Outcome and location> | AC-1 | <Dependencies and check>

## Testing
- [ ] AC-1 | <Command or manual steps> | <Result and evidence>

## Independent verification
- [ ] <Reviewer and reviewed revision>
- [ ] AC-1 | <Pass, fail, or blocked, with evidence and follow-up>
```
