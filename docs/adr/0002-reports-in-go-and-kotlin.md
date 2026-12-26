# 0002. Reports in Go and Kotlin with shared test files

- Status: Accepted
- Date: 2026-12-26

## Context
Reports must work offline on the phone and be the same on the web and over MCP.

## Decision
`internal/car` (Go) and `domain/` in the Android app implement the same calculations. Both
test suites read `testdata/reports/*.json`: input records, today's date and the expected
report. A change in one language fails the other's tests until it follows.

Reminder notifications are made on the phone from its own data, so there is no Firebase.
