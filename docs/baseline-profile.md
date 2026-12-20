# Baseline profile

Status: seeded, not generated, not measured. Nothing here claims a startup
improvement.

What exists:

- `manager/src/main/baselineProfiles/baseline-prof.txt` - a hand-written seed
  naming the cold-start classes. It is inert today (see below).

What is missing, and why it was not done without a device:

1. Generation. A real profile comes from running the app under the
   Macrobenchmark/Baseline Profile Gradle plugin (`androidx.baselineprofile`)
   with a `BaselineProfileRule` journey (cold start to first frame, open the
   Apps and Manage tabs) on a physical device or a managed device. That
   needs a new benchmark module, the plugin in `settings.gradle`, and a
   device to run it on. The generated file then replaces the seed.
2. Compilation into the APK. `manager/build.gradle` disables
   `CompileArtProfileTask` and excludes `androidx.profileinstaller`
   (both inherited from upstream's AGP 8.10 update). With the task
   disabled, `baseline-prof.txt` is not compiled into
   `assets/dexopt/baseline.prof`, so the seed currently does nothing.
   Enabling the task and deciding on profileinstaller (needed for the
   profile to be applied at install time on older Android; ART consumes
   the packaged profile directly on newer releases) must be verified with
   a real release build - ABI splits plus the universal APK are exactly
   the combination that may have motivated disabling it.
3. Measurement. Startup must be compared with Macrobenchmark
   (`StartupTimingMetric`, compilation mode `Partial` vs `None`) on a
   device before any number is quoted.

Until then the seed file documents intent and gives the generation step a
target path; it should not be cited as an optimisation in release notes.
