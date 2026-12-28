"""构建闸门自身的负例。"""
import runpy
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

matrix = runpy.run_path(str(Path(__file__).resolve().parents[1] / "check-business-modules.py"))


class MatrixTest(unittest.TestCase):
    def test_manifest_must_match_exact_profiles(self):
        check = matrix["read_profiles"]
        fields = ["food=standalone", "beauty=retail", "sales-channel=true",
                  "food-commerce=true", "retail-commerce=false"]
        def read(items):
            return check("\n".join("build.modules." + field for field in items))
        self.assertEqual(set(read(fields)), {"food-standalone", "commerce-embedded", "food-commerce-embedded"})
        for wrong in (fields[:-1], fields + fields, fields + ["unknown=true"],
                      fields[:2] + ["sales-channel=false"] + fields[3:], ["food=yes"] + fields[1:]):
            with self.assertRaises(RuntimeError):
                read(wrong)

    def test_dependencies_must_match_exactly(self):
        check = matrix["check_coordinates"]
        mall = [("ai.neargo.commerce", "commerce-" + name)
                for name in ("api", "core", "persistence", "spring-boot-starter")]
        check(mall, set())
        for wrong in (mall[:-1], mall + [("ai.neargo.shop", "commerce-api")],
                      mall + [("ai.neargo.shop", "food-core")], mall + mall):
            with self.assertRaises(RuntimeError):
                check(wrong, set())

    def test_reports_cannot_be_missing_stale_or_skipped(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            report = root / "TEST-example.Probe.xml"
            report.write_text('<testsuite tests="1" errors="0" failures="0"><testcase name="probe"><skipped/></testcase></testsuite>')
            for _ in range(2):
                with self.assertRaises(RuntimeError):
                    matrix["check_reports"](root, ["Probe"], set())
                matrix["clear_reports"](root)
                self.assertFalse(report.exists())

    def test_host_cannot_embed_module_classes_or_migrations(self):
        with tempfile.TemporaryDirectory() as tmp:
            for entry in ("ai/neargo/shop/beauty/Foo.class", "db/industry/food/V1__bad.sql"):
                with ZipFile(Path(tmp) / "host.jar", "w") as jar:
                    jar.writestr("BOOT-INF/classes/" + entry, b"")
                    with self.assertRaises(RuntimeError):
                        matrix["check_host"](jar)


if __name__ == "__main__":
    unittest.main()
