"""
Unit tests for vtl_migration.py — path-ref resolution (issue #39122).

Run from this directory:
  python3 -m unittest test_vtl_migration -v
  python3 -m pytest test_vtl_migration.py      (if pytest is installed)

The test file lives in scripts/ (not inside src/skills/) so xmcp does
not serve it as a skill resource.
"""

import sys
import os

# Allow importing vtl_migration without installing it
sys.path.insert(0, os.path.join(os.path.dirname(__file__), '../src/skills/dot-ui-vtl-migration/scripts'))

import json
import textwrap
import unittest
from pathlib import Path

from vtl_migration import (
    DA_RE,
    HOST_PATH_RE,
    Scan,
    _extend_unique,
    cmd_assets_plan,
    cmd_classify,
    path_key_to_filename,
    render_mode_entries,
    write_json,
)


# ─── helpers ─────────────────────────────────────────────────────────────────


def _field(type_var, field_var, values, type_id=None, field_id=None, component=False):
    return {
        "type": type_var,
        "typeId": type_id or f"type-{type_var}",
        "field": field_var,
        "fieldId": field_id or f"field-{field_var}",
        "values": values,
        "component": component,
    }


def _scan_from_fields(*fields):
    scan = Scan()
    for f in fields:
        scan.add_field(f)
    return scan


def _write_scan(workdir: Path, *fields):
    scan_dir = workdir / "scan"
    scan_dir.mkdir(parents=True, exist_ok=True)
    write_json(scan_dir / "part-1.json", list(fields))


# ─── regex ───────────────────────────────────────────────────────────────────


class TestRegex(unittest.TestCase):
    def test_da_re_matches(self):
        self.assertIsNotNone(DA_RE.match("/dA/abc-123"))
        self.assertIsNotNone(DA_RE.match("/dA/abc-123/file.vtl"))
        self.assertIsNone(DA_RE.match("/application/vtl/file.vtl"))

    def test_host_path_re_host_plus_path(self):
        m = HOST_PATH_RE.match("//demo.example.com/application/vtl/file.vtl")
        self.assertIsNotNone(m)
        self.assertEqual(m.group(1), "demo.example.com")
        self.assertEqual(m.group(2), "/application/vtl/file.vtl")

    def test_host_path_re_no_match_on_bare_path(self):
        self.assertIsNone(HOST_PATH_RE.match("/application/vtl/file.vtl"))

    def test_host_path_re_no_match_on_da(self):
        self.assertIsNone(HOST_PATH_RE.match("/dA/abc-123"))


# ─── path_key_to_filename ────────────────────────────────────────────────────


class TestPathKeyToFilename(unittest.TestCase):
    def test_host_path_produces_double_underscore_prefix(self):
        name = path_key_to_filename("//demo.example.com/vtl/file.vtl")
        self.assertTrue(name.startswith("__"))

    def test_bare_path_produces_single_underscore_prefix(self):
        name = path_key_to_filename("/application/vtl/file.vtl")
        self.assertTrue(name.startswith("_"))
        self.assertFalse(name.startswith("__"))

    def test_two_distinct_paths_produce_distinct_filenames(self):
        a = path_key_to_filename("//host1/file.vtl")
        b = path_key_to_filename("//host2/file.vtl")
        self.assertNotEqual(a, b)

    def test_no_path_separators_in_result(self):
        name = path_key_to_filename("//demo.example.com/a/b/c.vtl")
        self.assertNotIn("/", name)
        self.assertNotIn("\\", name)


# ─── Scan.add_field ───────────────────────────────────────────────────────────


class TestAddFieldPathParsing(unittest.TestCase):
    def test_da_path_goes_to_asset_refs(self):
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('/dA/abc-123/file.vtl')")
        )
        self.assertIn("abc-123", scan.asset_refs)
        self.assertEqual(len(scan.path_refs), 0)

    def test_host_path_goes_to_path_refs(self):
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('//demo.example.com/vtl/file.vtl')")
        )
        key = "//demo.example.com/vtl/file.vtl"
        self.assertIn(key, scan.path_refs)
        self.assertEqual(scan.path_refs[key]["host"], "demo.example.com")
        self.assertEqual(scan.path_refs[key]["path"], "/vtl/file.vtl")
        self.assertIn("T.f", scan.path_refs[key]["owners"])
        self.assertEqual(len(scan.asset_refs), 0)
        self.assertEqual(len(scan.other_paths), 0)

    def test_bare_absolute_path_goes_to_path_refs(self):
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('/application/vtl/url-title.vtl')")
        )
        key = "/application/vtl/url-title.vtl"
        self.assertIn(key, scan.path_refs)
        self.assertIsNone(scan.path_refs[key]["host"])
        self.assertEqual(scan.path_refs[key]["path"], "/application/vtl/url-title.vtl")
        self.assertEqual(len(scan.other_paths), 0)

    def test_relative_path_goes_to_other_paths(self):
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('relative/file.vtl')")
        )
        self.assertEqual(len(scan.path_refs), 0)
        self.assertEqual(len(scan.other_paths), 1)
        self.assertIn("T.f", scan.other_path_owners)

    def test_multiple_owners_for_same_path_key(self):
        scan = _scan_from_fields(
            _field("TypeA", "fieldA", "#dotParse('/application/vtl/shared.vtl')"),
            _field("TypeB", "fieldB", "#dotParse('/application/vtl/shared.vtl')"),
        )
        key = "/application/vtl/shared.vtl"
        owners = scan.path_refs[key]["owners"]
        self.assertIn("TypeA.fieldA", owners)
        self.assertIn("TypeB.fieldB", owners)
        self.assertEqual(len(scan.path_refs), 1)

    def test_field_with_mixed_path_types(self):
        values = (
            "#dotParse('/dA/abc-123')\n"
            "#dotParse('/application/vtl/file.vtl')\n"
            "#dotParse('//host/other.vtl')"
        )
        scan = _scan_from_fields(_field("T", "f", values))
        self.assertIn("abc-123", scan.asset_refs)
        self.assertIn("/application/vtl/file.vtl", scan.path_refs)
        self.assertIn("//host/other.vtl", scan.path_refs)
        self.assertEqual(len(scan.other_paths), 0)

    def test_no_duplicate_owners_for_same_path_key(self):
        # Same field appears twice (overlapping batch pages)
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('/vtl/file.vtl')"),
            _field("T", "f", "#dotParse('/vtl/file.vtl')"),  # duplicate
        )
        key = "/vtl/file.vtl"
        self.assertEqual(scan.path_refs[key]["owners"].count("T.f"), 1)


# ─── Scan serialization ───────────────────────────────────────────────────────


class TestScanSerialization(unittest.TestCase):
    def test_roundtrip_preserves_path_refs(self):
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('//host/file.vtl')")
        )
        scan2 = Scan.from_json(scan.to_json())
        self.assertEqual(scan2.path_refs, scan.path_refs)

    def test_from_json_missing_path_refs_key(self):
        # Old scan-result.json without pathRefs should load cleanly
        data = {
            "assetRefs": {}, "inlineFields": [], "coreFiles": [],
            "inlineClean": [], "inlineMigrated": [],
            "otherPaths": [], "otherPathOwners": [], "fieldRefs": {},
        }
        scan = Scan.from_json(data)
        self.assertEqual(scan.path_refs, {})


# ─── cmd_classify ─────────────────────────────────────────────────────────────


class TestCmdClassify(unittest.TestCase):
    def setUp(self):
        import tempfile
        self.tmp = Path(tempfile.mkdtemp())

    def _classify(self, *fields):
        _write_scan(self.tmp, *fields)
        return cmd_classify(self.tmp)

    def test_counts_path_references(self):
        result = self._classify(
            _field("T", "f1", "#dotParse('/a/b.vtl')"),
            _field("T", "f2", "#dotParse('//host/c.vtl')"),
        )
        self.assertEqual(result["counts"]["pathReferences"], 2)
        self.assertEqual(result["counts"]["assetReferences"], 0)

    def test_paths_to_resolve_shape(self):
        result = self._classify(
            _field("T", "f", "#dotParse('//demo.example.com/vtl/file.vtl')")
        )
        items = result["pathsToResolve"]
        self.assertEqual(len(items), 1)
        item = items[0]
        self.assertEqual(item["pathKey"], "//demo.example.com/vtl/file.vtl")
        self.assertEqual(item["host"], "demo.example.com")
        self.assertEqual(item["path"], "/vtl/file.vtl")
        self.assertIn("T.f", item["owners"])

    def test_bare_path_has_null_host(self):
        result = self._classify(_field("T", "f", "#dotParse('/application/vtl/file.vtl')"))
        item = result["pathsToResolve"][0]
        self.assertIsNone(item["host"])

    def test_other_paths_only_has_unrecognised_forms(self):
        result = self._classify(
            _field("T", "f1", "#dotParse('relative/file.vtl')"),
            _field("T", "f2", "#dotParse('/absolute/file.vtl')"),
        )
        self.assertEqual(result["counts"]["otherPaths"], 1)
        self.assertEqual(result["counts"]["pathReferences"], 1)


# ─── cmd_assets_plan ──────────────────────────────────────────────────────────


def _write_path_meta(workdir: Path, path_key: str, meta: dict):
    filename = path_key_to_filename(path_key)
    paths_dir = workdir / "paths"
    paths_dir.mkdir(parents=True, exist_ok=True)
    write_json(paths_dir / f"{filename}.json", meta)


def _write_da_meta(workdir: Path, da_id: str, meta: dict):
    assets_dir = workdir / "assets"
    assets_dir.mkdir(parents=True, exist_ok=True)
    write_json(assets_dir / f"{da_id}.json", meta)


def _base_meta(identifier="id-abc", inode="inode-1", file_name="file.vtl"):
    return {
        "identifier": identifier,
        "inode": inode,
        "languageId": 1,
        "contentType": "FileAsset",
        "live": True,
        "fileName": file_name,
        "binaryField": "asset",
        "path": f"/application/vtl/{file_name}",
        "hostName": "demo.example.com",
    }


class TestCmdAssetsPlanPathRefs(unittest.TestCase):
    def setUp(self):
        import tempfile
        self.tmp = Path(tempfile.mkdtemp())

    def _prepare_scan(self, *fields):
        _write_scan(self.tmp, *fields)
        cmd_classify(self.tmp)

    def test_resolved_path_ref_added_to_to_download(self):
        path_key = "/application/vtl/file.vtl"
        self._prepare_scan(_field("T", "f", f"#dotParse('{path_key}')"))
        _write_path_meta(self.tmp, path_key, _base_meta())
        result = cmd_assets_plan(self.tmp)
        self.assertEqual(len(result["toDownload"]), 1)
        self.assertEqual(result["toDownload"][0]["id"], "id-abc")
        self.assertIn("T.f", result["toDownload"][0]["usedBy"])

    def test_missing_paths_file_reports_unresolved(self):
        path_key = "/application/vtl/missing.vtl"
        self._prepare_scan(_field("T", "f", f"#dotParse('{path_key}')"))
        # No paths/<key>.json written
        result = cmd_assets_plan(self.tmp)
        self.assertEqual(len(result["toDownload"]), 0)
        self.assertTrue(any(path_key in u for u in result["unresolved"]))
        self.assertIn("T.f", result["unresolvedPathOwners"])

    def test_error_not_found_reports_unresolved(self):
        path_key = "/vtl/gone.vtl"
        self._prepare_scan(_field("T", "f", f"#dotParse('{path_key}')"))
        _write_path_meta(self.tmp, path_key, {"error": "not_found"})
        result = cmd_assets_plan(self.tmp)
        self.assertTrue(any("not_found" in u for u in result["unresolved"]))
        self.assertIn("T.f", result["unresolvedPathOwners"])

    def test_error_ambiguous_reports_candidate_count(self):
        path_key = "/vtl/ambiguous.vtl"
        self._prepare_scan(_field("T", "f", f"#dotParse('{path_key}')"))
        _write_path_meta(
            self.tmp, path_key,
            {"error": "ambiguous", "candidates": ["id-1", "id-2", "id-3"]},
        )
        result = cmd_assets_plan(self.tmp)
        self.assertTrue(any("ambiguous (3 candidates)" in u for u in result["unresolved"]))

    def test_duplicate_path_keys_same_identifier_merged(self):
        """Two path keys resolving to the same identifier → one toDownload entry."""
        pk1 = "//siteA/vtl/shared.vtl"
        pk2 = "/vtl/shared.vtl"
        self._prepare_scan(
            _field("TypeA", "fA", f"#dotParse('{pk1}')"),
            _field("TypeB", "fB", f"#dotParse('{pk2}')"),
        )
        meta = _base_meta(identifier="shared-id", file_name="shared.vtl")
        _write_path_meta(self.tmp, pk1, meta)
        _write_path_meta(self.tmp, pk2, meta)
        result = cmd_assets_plan(self.tmp)
        self.assertEqual(len(result["toDownload"]), 1)
        users = result["toDownload"][0]["usedBy"]
        self.assertIn("TypeA.fA", users)
        self.assertIn("TypeB.fB", users)

    def test_path_ref_and_da_ref_to_same_identifier_merged(self):
        """A /dA/ and a path ref pointing to the same file → one toDownload entry."""
        da_id = "shared-id"
        path_key = "/vtl/shared.vtl"
        self._prepare_scan(
            _field("TypeA", "fA", f"#dotParse('/dA/{da_id}')"),
            _field("TypeB", "fB", f"#dotParse('{path_key}')"),
        )
        meta = _base_meta(identifier=da_id, file_name="shared.vtl")
        _write_da_meta(self.tmp, da_id, meta)
        _write_path_meta(self.tmp, path_key, meta)
        result = cmd_assets_plan(self.tmp)
        self.assertEqual(len(result["toDownload"]), 1)
        users = result["toDownload"][0]["usedBy"]
        self.assertIn("TypeA.fA", users)
        self.assertIn("TypeB.fB", users)

    def test_incomplete_metadata_reports_unresolved(self):
        path_key = "/vtl/no-binary.vtl"
        self._prepare_scan(_field("T", "f", f"#dotParse('{path_key}')"))
        # Missing binaryField
        _write_path_meta(self.tmp, path_key, {"identifier": "x", "inode": "y"})
        result = cmd_assets_plan(self.tmp)
        self.assertTrue(any("incomplete metadata" in u for u in result["unresolved"]))
        self.assertIn("T.f", result["unresolvedPathOwners"])


# ─── render_mode_entries ──────────────────────────────────────────────────────


class TestRenderModeEntriesPathRefs(unittest.TestCase):
    def _field_refs(self, owner):
        return {"typeId": "type-1", "fieldId": "field-1", "component": False}

    def test_resolved_path_owner_included(self):
        """Field whose path ref resolved and is queued → render mode entry."""
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('/vtl/file.vtl')", type_id="t1", field_id="f1"),
        )
        identifier = "id-resolved"
        path_asset_owners = {identifier: ["T.f"]}
        entries = render_mode_entries(
            scan,
            queued_assets={identifier},
            migrated_assets=set(),
            unresolved_path_owners=[],
            path_asset_owners=path_asset_owners,
        )
        keys = [e["key"] for e in entries]
        self.assertIn("T.f", keys)

    def test_unresolved_path_owner_excluded(self):
        """Field whose path ref could not be resolved → NO render mode entry."""
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('/vtl/missing.vtl')", type_id="t1", field_id="f1"),
        )
        entries = render_mode_entries(
            scan,
            queued_assets=set(),
            migrated_assets=set(),
            unresolved_path_owners=["T.f"],
            path_asset_owners={},
        )
        self.assertEqual(entries, [])

    def test_other_path_owner_still_excluded(self):
        """Fields with truly unrecognised paths are still excluded."""
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('relative/file.vtl')", type_id="t1", field_id="f1"),
        )
        entries = render_mode_entries(
            scan,
            queued_assets=set(),
            migrated_assets=set(),
            unresolved_path_owners=[],
            path_asset_owners={},
        )
        self.assertEqual(entries, [])

    def test_field_with_mixed_resolved_and_unresolved_excluded(self):
        """Field with both resolved and unresolved path refs → excluded from render mode."""
        scan = _scan_from_fields(
            _field(
                "T", "f",
                "#dotParse('/vtl/ok.vtl')\n#dotParse('/vtl/missing.vtl')",
                type_id="t1", field_id="f1",
            ),
        )
        # /vtl/ok.vtl resolved → in path_asset_owners; /vtl/missing.vtl did not
        entries = render_mode_entries(
            scan,
            queued_assets={"id-ok"},
            migrated_assets=set(),
            unresolved_path_owners=["T.f"],
            path_asset_owners={"id-ok": ["T.f"]},
        )
        self.assertEqual(entries, [])

    def test_already_component_field_skipped(self):
        """Field already in component render mode is not re-queued."""
        scan = _scan_from_fields(
            _field("T", "f", "#dotParse('/vtl/file.vtl')", type_id="t1", field_id="f1",
                   component=True),
        )
        entries = render_mode_entries(
            scan,
            queued_assets={"id-x"},
            migrated_assets=set(),
            unresolved_path_owners=[],
            path_asset_owners={"id-x": ["T.f"]},
        )
        self.assertEqual(entries, [])

    def test_backward_compat_no_new_args(self):
        """Calling render_mode_entries without new args (old scan-results) must not crash."""
        scan = Scan()
        entries = render_mode_entries(scan, queued_assets=set(), migrated_assets=set())
        self.assertEqual(entries, [])


# ─── _extend_unique ───────────────────────────────────────────────────────────


class TestExtendUnique(unittest.TestCase):
    def test_adds_missing_items(self):
        lst = ["a"]
        _extend_unique(lst, ["b", "c"])
        self.assertEqual(lst, ["a", "b", "c"])

    def test_does_not_add_duplicates(self):
        lst = ["a", "b"]
        _extend_unique(lst, ["a", "c"])
        self.assertEqual(lst, ["a", "b", "c"])


if __name__ == "__main__":
    unittest.main()
