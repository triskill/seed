# Stability fixes implementation plan

Goal: correct startup and model identity on main without changing packaging or introducing another service. Work in review/stability-fixes. Keep each fix independently revertible.

1. Port the regression tests from 7060389. Run `python -m pytest tests/test_cli_model_identity.py` in backend before and after qualifying CLI model IDs in `orchestrator.py`. Check native RPC IDs and partial selections remain unchanged. Set `SEED_TEST_PI_BUNDLE` to a trusted local Pi 0.84.2 package for the offline resolver probe.
2. Port RuntimeStartAdmissionTest from a289cd4. Run `./gradlew :app:testDebugUnitTest --tests '*RuntimeStartAdmissionTest'` in android before and after wiring the admission decision into MainActivity. Existing bindings must not be reset or duplicated.
3. Run the backend and Android unit suites, check the diff and compare any failures with unchanged main before integration. Keep device acceptance separate: test extraction to Ready and model selection on a disposable device.
4. Defer 97acf92 and 70eb22a together. The former mixes mandatory ARM64 assets, startup validation of saved settings and task reporting; the latter only adjusts the new installer. Reconsider separately with both ABI builds and partial-settings recovery tested.
