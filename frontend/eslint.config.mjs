import vue from "eslint-plugin-vue";
import ts from "typescript-eslint";

export default [
  ...vue.configs["flat/essential"],
  { files: ["**/*.ts"], languageOptions: { parser: ts.parser } },
  {
    files: ["**/*.vue"],
    languageOptions: { parserOptions: { parser: ts.parser } },
  },
  {
    files: ["**/*.{ts,mjs,vue}"],
    rules: {
      "no-debugger": "error",
      "no-unreachable": "error",
      "no-dupe-keys": "error",
      "no-constant-condition": "error",
      "no-async-promise-executor": "error",
      eqeqeq: ["error", "always", { null: "ignore" }],
    },
  },
];
