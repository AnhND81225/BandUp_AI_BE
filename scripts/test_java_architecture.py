"""Package boundaries checked by the existing stdlib unittest CI step."""

from pathlib import Path
import re
import tempfile
import unittest
import xml.etree.ElementTree as ET


def without_literals(source):
    return re.sub(
        r'"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|/\*[\s\S]*?\*/|//[^\n]*',
        "",
        source,
    )


def check_cycles(graph):
    visited, active = set(), []

    def visit(node):
        if node in active:
            raise AssertionError("Package cycle: " + " -> ".join(active + [node]))
        if node in visited:
            return
        active.append(node)
        for target in sorted(graph.get(node, ())):
            visit(target)
        active.pop()
        visited.add(node)

    for node in sorted(graph):
        visit(node)


def check_module(module):
    base = module / "src/main/java"
    files = sorted(base.rglob("*.java"))
    assert files, f"No Java sources: {module}"
    sources = {}
    applications = []
    for path in files:
        source = without_literals(path.read_text())
        package = re.search(r"^package ([\w.]+);", source, re.M).group(1)
        assert path.relative_to(base).parent == Path(package.replace(".", "/")), path
        assert not {"common", "utils", "helpers"} & set(package.split(".")), package
        sources[package + "." + path.stem] = (package, source)
        if "@SpringBootApplication" in source:
            applications.append((package, path.stem))
    assert len(applications) == 1, f"Expected one composition root: {module}"
    root, app = applications[0]
    graph = {}
    for name, (package, source) in sources.items():
        assert package == root or package.startswith(root + "."), name
        assert package != root or name == root + "." + app, f"Flat root class: {name}"
        graph.setdefault(package, set())
        # Includes static imports and fully qualified type references; ignores strings/comments.
        body = re.sub(r"^package [\w.]+;", "", source, flags=re.M)
        for reference in re.findall(r"\bcom\.bandup\.[\w.]+", body):
            target = reference.rstrip(".")
            while target and target not in sources:
                target = target.rpartition(".")[0]
            assert target, f"Cross-service or unresolved Java reference in {name}: {reference}"
            target_package = sources[target][0]
            assert target_package != root, f"Feature imports composition root: {name}"
            if target_package != package:
                graph[package].add(target_package)
    check_cycles(graph)
    return len(files), len(graph)


class JavaArchitectureTest(unittest.TestCase):
    def test_all_maven_modules(self):
        root = Path(__file__).resolve().parents[1]
        pom = ET.parse(root / "pom.xml")
        modules = pom.findall("{*}modules/{*}module")
        self.assertTrue(modules)
        for element in modules:
            with self.subTest(module=element.text):
                count, packages = check_module(root / element.text)
                self.assertGreater(count, 0)
                self.assertGreater(packages, 1)

    def test_cycle_is_rejected(self):
        with self.assertRaisesRegex(AssertionError, "Package cycle"):
            check_cycles({"feature": {"persistence"}, "persistence": {"feature"}})
        check_cycles({"api": {"feature"}, "feature": {"persistence"}})

    def test_service_boundary_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            module = Path(directory)
            package = module / "src/main/java/com/bandup/example"
            package.mkdir(parents=True)
            (package / "ExampleApplication.java").write_text(
                "package com.bandup.example;\n@SpringBootApplication class ExampleApplication {}"
            )
            feature = package / "feature"
            feature.mkdir()
            (feature / "Example.java").write_text(
                "package com.bandup.example.feature;\n"
                "import com.bandup.other.PrivateStore;\nclass Example {}"
            )
            with self.assertRaisesRegex(AssertionError, "Cross-service"):
                check_module(module)


if __name__ == "__main__":
    unittest.main()
