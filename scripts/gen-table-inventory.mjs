// Keep the existing Node command for contributors and check-generated-docs.
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const script = fileURLToPath(new URL("./table_inventory.py", import.meta.url));
execFileSync("python3", [script, "--only", "inventory", ...process.argv.slice(2)], { stdio: "inherit" });
