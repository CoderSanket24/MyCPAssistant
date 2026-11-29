<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# MyCPAssistant Changelog

## [Unreleased]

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
