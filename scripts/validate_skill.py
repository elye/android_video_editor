"""Validate this repository's single-file Tau skill without third-party packages."""
from pathlib import Path
import re

root = Path(__file__).resolve().parents[1]
path = root / ".agents/skills/reverse-engineering-anything/SKILL.md"
text = path.read_text()
assert text.startswith("---\n"), "Missing YAML frontmatter"
_, frontmatter, body = text.split("---", 2)
fields = dict(line.split(": ", 1) for line in frontmatter.strip().splitlines())
assert set(fields) == {"name", "description"}, "Frontmatter must have only name and description"
name = fields["name"]
assert re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", name) and len(name) <= 64
assert name == path.parent.name
assert fields["description"] and not any(c in fields["description"] for c in "<>")
assert "TODO" not in body and "PLACEHOLDER" not in body
assert len(text.splitlines()) < 500
print(f"Skill validated: {path.relative_to(root)}")
