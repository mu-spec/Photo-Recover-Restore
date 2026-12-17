# Phase 15B Native Engine Correction Round 3

Starting point: `7ae51a611bb9d42b01b531feb041e44e6951cffa` (parent `d0bb02c37626ea9584021b6616da04112ecbe2e7`).

## Failure analysis and corrections

1. **Acknowledgement delivery assertion:** the bridge correctly awaits the Pigeon send acknowledgement and catches send failures as `false`. The injected `RecordingDispatcher` delegated `dispatch()` directly to `UnconfinedTestDispatcher`, whose direct dispatch contract requires its internal `YieldContext`; using it as a general dispatcher makes the fake fail before a valid acknowledgement can complete. Replaced the delegate with `StandardTestDispatcher` on the same test scheduler, preserving a queued main-dispatcher hop and the valid encoded Pigeon acknowledgement. No production delivery semantics were relaxed.
2. **Deferred/verified hash counts:** aggregate generation correctly computed both retained-candidate counts and `RecoveryDiagnostics` retained them. The terminal event construction omitted both aggregate values, leaving model defaults at zero even though diagnostics had the correct values. Passed both diagnostics fields into `ScanTerminatedEvent`; no hash accounting or validation behavior changed.
3. **Legacy symlink traversal:** traversal relies on canonical paths for both the visited-directory set and root confinement. `canonicalOf` preferred a reflective NIO resolution path, which can fail on runtime/platform configurations while not throwing and thereby return an alias path. Prefer the cross-version `File.canonicalPath` resolution and retain reflective NIO as the exception fallback. Added explicit test assertions that the cycle and alias canonical paths equal their actual targets, while preserving expected unique file output and all confinement checks.
4. **Same-item rediscovery / distinct candidate identity:** the fixture already asserts that the original and rediscovered same physical file share a candidate ID. Its final assertion compared those same two list entries while its comment required the distinct third candidate to have a different ID. Corrected the assertion to compare entry 0 with entry 2 and added an explicit stable-ID assertion for entries 0 and 1. Production candidate identity remains path-derived; hash grouping does not merge independently recoverable files.

## CoroutineStart.ATOMIC audit

Retained `CoroutineStart.ATOMIC` in `RecoveryCoordinator.start`. It closes the cancel-before-dispatch gap: the coroutine must enter `runScan` so its `finally` terminal cleanup executes. If cancellation occurs before the controller is attached, the controller's atomic cancelled flag is observed by `attachJob` and cancels the job; if the body starts first, `runScan`'s initial `controller.checkActive()` observes cancellation. The cleanup's terminal event is delivered under `NonCancellable`. No evidence showed that changing start mode would improve lifecycle safety; removing ATOMIC could instead skip the coroutine body/finally when already cancelled.

## Verification limitations

Per owner instruction, no analysis, tests, compilation, builds, benchmarks, or emulators were run in Arena. `git diff --check` was run and passed. Do not interpret source inspection or that whitespace check as test/build verification. The owner-reported prior 529 native / 231 Flutter test totals are preserved; no tests were removed, skipped, disabled, or weakened.
