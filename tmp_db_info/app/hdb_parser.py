"""Parse cfg_hdb_object.object_data (CfgHistoryRecord XML) into property diffs."""

from __future__ import annotations

import xml.etree.ElementTree as ET
from dataclasses import dataclass


@dataclass
class PropertyChange:
    path: str
    old_value: str | None
    new_value: str | None


def parse_history_xml(xml_text: str | None) -> dict:
    if not xml_text or not xml_text.strip():
        return {"changes": [], "rawSections": [], "error": None}
    try:
        # History payloads use Windows newlines; ElementTree tolerates them.
        root = ET.fromstring(xml_text.strip())
    except ET.ParseError as e:
        return {"changes": [], "rawSections": [], "error": str(e)}

    former_root = root.find("former_value")
    action_root = root.find("action")
    if former_root is None and len(root) > 0:
        # Some payloads nest under CfgHistoryRecord only
        for child in root:
            tag = _local_tag(child.tag)
            if tag == "former_value":
                former_root = child
            elif tag == "action":
                action_root = child

    changes = diff_options(former_root, action_root)
    if not changes:
        changes = diff_scalars(former_root, action_root)

    return {
        "changes": [_change_dict(c) for c in changes],
        "rawSections": {
            "former": ET.tostring(former_root, encoding="unicode")[:4000] if former_root is not None else None,
            "action": ET.tostring(action_root, encoding="unicode")[:4000] if action_root is not None else None,
        },
        "error": None,
    }


def _change_dict(c: PropertyChange) -> dict:
    return {"path": c.path, "oldValue": c.old_value, "newValue": c.new_value}


def _local_tag(tag: str) -> str:
    if "}" in tag:
        return tag.split("}", 1)[1]
    return tag


def _attr(el: ET.Element | None, *names: str) -> str | None:
    if el is None:
        return None
    for n in names:
        v = el.attrib.get(n)
        if v is not None and v != "":
            return v
    return None


def find_options_blocks(root: ET.Element | None) -> list[ET.Element]:
    """Blocks that carry list_pair / str_pair (options, userProperties, etc.)."""
    if root is None:
        return []
    blocks: list[ET.Element] = []
    seen: set[int] = set()
    for el in root.iter():
        tag = _local_tag(el.tag)
        has_pairs = any(_local_tag(c.tag) == "list_pair" for c in el)
        if tag == "options" or (has_pairs and tag.endswith("Properties")):
            oid = id(el)
            if oid not in seen:
                seen.add(oid)
                blocks.append(el)
    if not blocks and has_pairs_any(root):
        return [root]
    return blocks


def has_pairs_any(root: ET.Element | None) -> bool:
    if root is None:
        return False
    for el in root.iter():
        if _local_tag(el.tag) == "list_pair":
            return True
    return False


def _merge_options(blocks: list[ET.Element], action_filter: str | None) -> dict[str, str]:
    out: dict[str, str] = {}
    for block in blocks:
        act = _attr(block, "action")
        if action_filter is not None and act != action_filter:
            continue
        for list_pair in block.iter():
            if _local_tag(list_pair.tag) != "list_pair":
                continue
            section = _attr(list_pair, "key") or "option"
            for str_pair in list_pair:
                if _local_tag(str_pair.tag) != "str_pair":
                    continue
                key = _attr(str_pair, "key")
                val = _attr(str_pair, "value")
                if not key:
                    continue
                path = f"option.{section}.{key}"
                out[path] = val if val is not None else ""
    return out


def _merge_neutral(blocks: list[ET.Element]) -> dict[str, str]:
    merged: dict[str, str] = {}
    for block in blocks:
        act = _attr(block, "action")
        if act not in (None, "change", "add"):
            continue
        merged.update(_merge_options([block], None))
    return merged


def diff_options(former_root: ET.Element | None, action_root: ET.Element | None) -> list[PropertyChange]:
    f_blocks = find_options_blocks(former_root)
    a_blocks = find_options_blocks(action_root)

    f_change = _merge_options(f_blocks, "change")
    f_delete = _merge_options(f_blocks, "delete")
    f_add = _merge_options(f_blocks, "add")
    a_change = _merge_options(a_blocks, "change")
    a_neutral = _merge_neutral(a_blocks)
    a_fwd = {**a_neutral, **a_change}

    diffs: list[PropertyChange] = []
    if f_delete and f_add:
        keys = sorted(set(f_delete) | set(f_add) | set(a_fwd))
        for path in keys:
            old_v, new_v = f_delete.get(path), a_fwd.get(path)
            if old_v != new_v:
                diffs.append(PropertyChange(path, old_v, new_v))
        return diffs

    keys = sorted(set(f_change) | set(f_delete) | set(f_add) | set(a_fwd))
    for path in keys:
        old_changed = f_change.get(path)
        new_val = a_change.get(path) if path in a_change else a_fwd.get(path)
        deleted = f_delete.get(path)
        added_former = f_add.get(path)

        if old_changed is not None and new_val is not None:
            if old_changed != new_val:
                diffs.append(PropertyChange(path, old_changed, new_val))
            continue
        if new_val is not None and old_changed is None:
            undo = deleted is not None and deleted == new_val
            is_add = undo or (deleted is None and added_former is None)
            if is_add:
                diffs.append(PropertyChange(path, None, new_val))
            elif deleted is not None and deleted != new_val:
                diffs.append(PropertyChange(path, deleted, new_val))
            continue
        if deleted is not None and new_val is None:
            diffs.append(PropertyChange(path, deleted, None))
    return diffs


def _collect_cfg_elements(root: ET.Element | None) -> list[ET.Element]:
    if root is None:
        return []
    found: list[ET.Element] = []
    for el in root.iter():
        tag = _local_tag(el.tag)
        if tag.startswith("Cfg") and not tag.endswith("Update"):
            found.append(el)
        elif tag.endswith("Update") and tag.startswith("Cfg"):
            found.append(el)
    return found


def diff_scalars(former_root: ET.Element | None, action_root: ET.Element | None) -> list[PropertyChange]:
    """Attribute diff on Cfg* elements when no option pairs are present."""
    f_el = _collect_cfg_elements(former_root)
    a_el = _collect_cfg_elements(action_root)
    if not f_el and not a_el:
        return []
    f = f_el[0] if f_el else None
    a = a_el[0] if a_el else None
    skip = {"DBID", "tenantDBID", "ownerDBID"}
    keys = set()
    if f is not None:
        keys.update(k for k in f.attrib if k not in skip)
    if a is not None:
        keys.update(k for k in a.attrib if k not in skip)
    diffs: list[PropertyChange] = []
    for k in sorted(keys):
        old_v = f.attrib.get(k) if f is not None else None
        new_v = a.attrib.get(k) if a is not None else None
        if old_v != new_v:
            diffs.append(PropertyChange(k, old_v, new_v))
    return diffs