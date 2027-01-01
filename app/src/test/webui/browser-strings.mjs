import fs from "node:fs";

// The VM fixtures run scripts without a module loader. Inline the production locale imports.
export function browserStringsSource() {
  const read = path => fs.readFileSync(new URL("../../main/assets/webui/" + path, import.meta.url), "utf8");
  return read("i18n.js").replace(/^import (\w+) from "\.\/(i18n\/[^"]+)";/gm,
    (_, name, file) => read(file).replace("export default ", "const " + name + " = "));
}
