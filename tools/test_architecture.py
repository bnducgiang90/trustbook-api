"""Exercise the source guard in temporary Git repositories, without Spring or a database."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest


CHECK = Path(__file__).with_name("ArchitectureCheck.java").resolve()
JAVA = Path(os.environ["JAVA_HOME"]) / "bin" / "java" if "JAVA_HOME" in os.environ else "java"
ROOT = "org.klkt.klktaccouting"


class ArchitectureTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.repo = Path(folder.name)
        self.git("init", "-q")
        self.git("config", "user.name", "Architecture test")
        self.git("config", "user.email", "architecture@example.invalid")
        self.git("config", "commit.gpgSign", "false")
        self.git("config", "core.hooksPath", ".no-hooks")
        self.source("portal", "Old", 'class Old { String sql = "select 1"; }')
        self.baseline = self.commit()

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, text=True).strip()

    def commit(self):
        self.git("add", ".")
        self.git("commit", "-qm", "fixture")
        return self.git("rev-parse", "HEAD")

    def source(self, package, name, body):
        qualified = ROOT + "." + package
        folder = self.repo / "src/main/java" / qualified.replace(".", "/")
        folder.mkdir(parents=True, exist_ok=True)
        (folder / (name + ".java")).write_text(f"package {qualified};\n{body}\n", encoding="utf-8")

    def check(self, *args, status=0):
        result = subprocess.run([JAVA, CHECK, *args], cwd=self.repo, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        self.assertEqual(result.returncode, status, result.stdout)
        return result.stdout

    def test_valid_layers_technical_bindings_and_existing_debt(self):
        self.source("controller.purchase", "PurchaseController", """
            @RestController class PurchaseController {
                PurchaseService service;
                ResponseEntity<JsonNode> save(@RequestBody JsonNode params) throws SQLException {
                    return ResponseEntity.ok(service.save(params));
                }
            }""")
        self.source("service.purchase", "PurchaseService", """
            @Service class PurchaseService {
                PurchaseRepository repository;
                @Transactional(rollbackFor = SQLException.class)
                public JsonNode save(JsonNode params) throws SQLException {
                    return repository.save(params);
                }
            }""")
        self.source("repository.purchase", "PurchaseRepository", """
            @Repository class PurchaseRepository {
                private static final String SAVE = "purchase.save_receipt";
                IDatabaseExecutor db;
                // SELECT 1 is a comment, not a query.
                public JsonNode save(JsonNode params) throws SQLException {
                    Map<String, Object> bind = Map.of("p_params", params.toString());
                    return db.executeProcedureToJson(SAVE, bind);
                }
            }""")
        self.source("core.database.impl", "Cursor", 'class Cursor { Connection conn; String prefix = "CALL "; }')
        self.source("portal", "Old", '\nclass Old { String sql = "select 1"; int fixed; }')
        self.assertIn("5 Java file(s), 0 violation(s)", self.check())

    def test_staged_untracked_and_committed_changes(self):
        self.source("portal", "Old", 'class Old { String sql = "select 1"; String copy = "select 1"; }')
        self.git("add", ".")
        self.source("commerce", "Orders", """
            @RestController class Orders {
                PurchaseRepository repository;
                IDatabaseExecutor db;
                @Transactional Map save(@RequestBody OrderDto value) { return null; }
                record OrderDto(String number) {}
            }""")
        self.source("service.portal", "BookService", """
            @Service class BookService {
                HttpServletRequest request;
                JdbcTemplate jdbc;
                public List<String> rows(Map params) { return null; }
            }""")
        self.source("repository.purchase", "BadRepository", """
            class BadRepository {
                IDatabaseExecutor db;
                public JsonNode save(JsonNode p) {
                    return db.executeProcedureToJson(p.path("proc").asText(), null);
                }
            }""")
        self.source("reports", "Views", '''
            enum Views { BOOK;
                String sql = """
                    SELECT amount
                    FROM internal_fixture
                    """;
            }''')
        self.source("jobs", "Job", "class Job { void run() { db.executeQueryToJson(sql, null); } }")
        output = self.check(status=1)
        for code in ("PACKAGE", "LAYER", "EXECUTOR", "TX", "DTO", "HTTP", "JDBC", "PROCEDURE"):
            self.assertIn(f"[{code}]", output)
        self.assertIn("BookService.java", output)
        self.assertEqual(output.count("[JSON]"), 3, output)
        self.assertEqual(output.count("[SQL]"), 3, output)
        self.assertNotIn("internal_fixture", output)
        self.commit()
        self.assertIn("Old.java", self.check("--base", self.baseline, status=1))

    def test_unstaged_change_and_inventory(self):
        self.source("portal", "Old", 'class Old { String sql = "select 2"; }')
        diff = self.check(status=1)
        self.assertIn("[SQL]", diff)
        self.assertNotIn("[PACKAGE]", diff)
        self.assertIn("[PACKAGE]", self.check("--all", status=1))


if __name__ == "__main__":
    unittest.main(verbosity=2)
