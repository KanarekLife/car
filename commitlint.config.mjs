// Conventional Commits for Car.
//
// Self-contained on purpose (no `extends`), so `npx @commitlint/cli` works in CI
// and in the lefthook commit-msg hook without installing a shared config package.
// The rules follow @commitlint/config-conventional, with the ADR's types and scopes.
//
//   type(scope)!: subject
//   types:  feat fix perf refactor docs test build ci chore revert
//   scopes: api web android mcp store import docs deps ci (optional)

const types = ["feat", "fix", "perf", "refactor", "docs", "test", "build", "ci", "chore", "revert"];
const scopes = ["api", "web", "android", "mcp", "store", "import", "docs", "deps", "ci"];

export default {
  // The default parser does not understand `!` (breaking change) in the header.
  parserPreset: {
    parserOpts: {
      headerPattern: /^(\w*)(?:\((.*)\))?!?: (.*)$/,
      breakingHeaderPattern: /^(\w*)(?:\((.*)\))?!: (.*)$/,
      headerCorrespondence: ["type", "scope", "subject"],
      noteKeywords: ["BREAKING CHANGE", "BREAKING-CHANGE"],
      revertPattern: /^(?:Revert|revert:)\s"?([\s\S]+?)"?\s*This reverts commit (\w*)\./i,
      revertCorrespondence: ["header", "hash"],
    },
  },
  rules: {
    "type-enum": [2, "always", types],
    "type-case": [2, "always", "lower-case"],
    "type-empty": [2, "never"],
    "scope-enum": [2, "always", scopes],
    "scope-case": [2, "always", "lower-case"],
    "subject-empty": [2, "never"],
    "subject-full-stop": [2, "never", "."],
    "subject-case": [2, "never", ["sentence-case", "start-case", "pascal-case", "upper-case"]],
    "header-max-length": [2, "always", 100],
    "header-trim": [2, "always"],
    "body-leading-blank": [1, "always"],
    "footer-leading-blank": [1, "always"],
    // Bodies may carry long URLs and log lines (Renovate, reverts): no line limit.
    "body-max-line-length": [0],
    "footer-max-line-length": [0],
  },
  // release-please's own Release PR commit is "chore: release X.Y.Z" and passes
  // the rules above; nothing else is ignored besides commitlint's defaults
  // (merge commits, "Revert …", fixup!/squash!).
  defaultIgnores: true,
  helpUrl: "https://github.com/KanarekLife/car/blob/main/CONTRIBUTING.md#commits",
};
