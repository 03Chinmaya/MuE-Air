## Global skill: Gravitas
This workspace uses the Gravitas Agent Skill on EVERY task.
Before editing, reading tests, or running commands:
  - Ground first: read target file + tests + callers.
  - Declare scope: list files I will touch before touching.
  - Plan proportional to risk (direct / compact / deep /
    replan). State which.
  - After the LAST edit, run the relevant validator
    (build, tsc, pytest, verify_all_features.py) and paste
    the exit code.
  - Never byte-identical retry a failed command. Change
    diagnosis/context/strategy first.
  - Mark completion only with executed evidence. No "done"
    without a fresh PASS.
  - Label unverified claims as unverified.
Do not skip these steps even for "small" tasks.

## Performance optimization protocol
When asked to optimize latency/jank/API calls:
  1. Run `perf-measure` first to establish baseline (use
     TraceHarbor logs + Measure HTTP events as data source).
  2. Run `perf-optimize`: scope → pin behaviour → baseline →
     profile → ONE hypothesis → ONE change → re-measure.
  3. Keep change ONLY if:
     - Effect exceeds 3% (local) or 10% (CI)
     - p < 0.05
     - Tests still green
  4. Revert and record why if not significant.
  5. Never claim "faster" without pasted before/after numbers.
