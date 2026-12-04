<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# MyCPAssistant Changelog

## [Unreleased]

## [1.1.3] - 2026-12-04
### Changed
- Changed default solution output directory from `src` to `.` (project root), with overlapping source-root guards and project-root folder-picker normalization.

### Fixed
- Made the **CP Tests** sidebar responsive across narrow and wide tool window widths (auto-wrapping header actions, metadata/status badges, card headers, and footer controls without clipping or slow-resize lag).
- Standardized rounded button borders and symmetrical icon-to-border padding across toolbar, card, and footer buttons (`Collapse All`, `Copy`, `Run Test`, `Settings`, `Run All`, `Add Test Case`), and prevented unnecessary vertical scrollbars on short text areas.
- Fixed deleting the first / last remaining test case (`✕` on **Test #1** now removes the card and deletes its disk files cleanly, showing a **No test cases** prompt until a new test is added).

## [1.1.2] - 2026-12-03
### Fixed
- Replaced `FileEditorManager.openEditor(OpenFileDescriptor, boolean)` (deprecated in IntelliJ IDEA 2026.3) with `OpenFileDescriptor(project, file).navigate(true)` for zero-warning compatibility on IntelliJ IDEA 2026.3+.

## [1.1.1] - 2026-12-02
### Fixed
- Replaced the deprecated `DynamicBundle(String)` constructor call in `MyBundle` with `DynamicBundle(Class<?>, String)` for clean IntelliJ IDEA 2026.3+ compatibility.
- Replaced deprecated `FileEditorManager.openFile(VirtualFile, boolean)` calls with `FileEditorManager.openEditor(OpenFileDescriptor, boolean)` when opening generated problem files.

## [1.1.0] - 2026-12-02
### Added
- Native JetBrains New UI icons (`AllIcons`) and rounded pill status badges (`Passed`, `Failed`, `Error`, `TLE`, `Stopped`).
- Collapsible test case cards with chevron toggles, double-click header collapse, Expand/Collapse All button, and optional auto-collapse for passing tests.
- Side-by-side **Diff** viewer (`DiffManager`) on failed/timed-out tests, **Accept** output button, and quick **Copy Input** action.
- Captured `System.err` debug output displayed cleanly in a dedicated **Debug (stderr)** box on test cards.
- One-click **Copy** solution button (with `Copy as Main` option stripping `package ...;` and renaming `public class` to `Main` for AtCoder/CSES/CodeChef).
- Single dismissible **Compilation Error** banner at the top of the panel instead of duplicating compiler errors on every card.
- Cooperative **Stop** button + live compile/test progress status and **Re-run Failed** action.
- Per-problem metadata persistence (`.meta.json`) displaying judge group, time/memory limits, clickable **Open Problem** URL link, and judge time-limit enforcement.
- Onboarding empty state with **Create CP File** and **Settings** quick actions.
- Live Competitive Companion server status pill in the footer (click to restart) with automatic port restart when updated in Settings.
- Upgraded Settings UI with folder chooser buttons, file extension combo box, configurable timeout, strict whitespace matching, floating-point epsilon tolerance, auto-collapse toggle, `Copy as Main` toggle, and **Reset to Default** template button.

## [1.0.1] - 2026-11-29
### Fixed
- Fixed a Virtual File System write-access crash (`Write access is allowed inside write-action only`) when adding custom test cases or running tests on a project where `.cptests/` did not yet exist.
- Added first-class support for manually created Java/solution files so the **CP Tests** sidebar automatically detects them, binds custom test cases to the active file, and avoids falling back to stale previous problems.
- Prevented background `.cptests/` saves from polluting the editor Undo stack and guarded test directory lookups against synchronous VFS refreshes during read actions.

## [1.0.0] - 2026-11-11
### Added
- Initial public release of **MyCPAssistant** on JetBrains Marketplace.
- Full Competitive Companion integration listening on port 27121 (Codeforces, AtCoder, LeetCode, CodeChef, CSES, and 60+ platforms).
- Interactive CPH / KHelper style right sidebar with auto-sizing test cards, live execution timing, and status pills (PASS, FAIL, ERROR, TLE).
- In-memory live editor compilation (no need to save before running tests).
- Clean directory architecture: solution files in `src/`, all test cases stored in a dedicated `.cptests/` directory.
- Auto-sync: automatically detects and displays test cases for the problem active in the editor tab.
- Custom test cases support with automatic disk synchronization.
- Configurable code templates, listener port, output and test case directories under Settings -> Tools -> Custom CP Companion.
- Keyboard shortcuts: `Ctrl+Shift+F10` to run tests and `Ctrl+Alt+N` to manually create a CP file.
