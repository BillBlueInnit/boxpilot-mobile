"""Checks the Swift sources without a Mac.

    python scripts/check-ios.py

Xcode is the judge; this finds what a machine without it can: syntax errors,
strings and engine calls that do not exist, and wrong argument labels. Needs
the packages tree-sitter and tree-sitter-swift, and ios/Generated
(scripts/build-rust.sh swift, scripts/gen-strings.py).
"""

import pathlib
import re
import sys

import tree_sitter_swift
from tree_sitter import Language, Parser

ROOT = pathlib.Path(__file__).resolve().parent.parent / "ios"
parser = Parser(Language(tree_sitter_swift.language()))
problems = []


def words(parameters):
    """Argument labels of a parameter list: (label, has a default)."""
    depth, part, parts = 0, "", []
    for c in parameters:
        depth += c in "([{<"
        depth -= c in ")]}" or (c == ">" and not part.endswith("-"))
        if c == "," and depth == 0:
            parts.append(part)
            part = ""
        else:
            part += c
    parts.append(part)
    return [(p.split(":")[0].split()[0].strip("`"), "=" in p) for p in parts if ":" in p]


api = (ROOT / "Generated/BoxPilotFFI.swift").read_text("utf8")
protocol = api[api.index("public protocol BoxPilotProtocol") :]
protocol = protocol[: protocol.index("\n}\n")]
methods = {m[1]: words(m[2]) for m in re.finditer(r"func (\w+)\((.*?)\)", protocol)}
records = {}
for m in re.finditer(r"\npublic struct (\w+): Equatable, Hashable \{(.*?)\n\}\n", api, re.S):
    init = re.search(r"public init\((.*?)\) \{", re.sub(r"/\*\*.*?\*/", "", m[2], flags=re.S), re.S)
    records[m[1]] = words(init[1])
strings = {}
for m in re.finditer(r"static (?:var|func) (\w+)(?:\((.*?)\))?", (ROOT / "Generated/L10n.swift").read_text("utf8")):
    strings[m[1]] = None if m[2] is None else m[2].count("_ ")


def text(node):
    return node.text.decode("utf8")


def labels(call):
    """Labels of a call's arguments, and whether a trailing closure follows."""
    suffix = next((c for c in call.children if c.type == "call_suffix"), None)
    if suffix is None:
        return None, False
    arguments = next((c for c in suffix.children if c.type == "value_arguments"), None)
    found = []
    for a in arguments.children if arguments else []:
        if a.type == "value_argument":
            label = next((c for c in a.children if c.type == "value_argument_label"), None)
            found.append(text(label) if label else None)
    return found, any(c.type == "lambda_literal" for c in suffix.children)


def check_labels(where, name, given, wanted):
    """The given labels have to be the wanted ones in order, less some defaults."""
    names = [w for w, _ in wanted]
    unknown = [g for g in given if g not in names]
    missing = [w for w, optional in wanted if not optional and w not in given]
    if unknown or missing or [n for n in names if n in given] != given:
        problems.append(f"{where}: {name}({', '.join(map(str, given))}) wants ({', '.join(names)})")


def walk(node, where):
    if node.type == "ERROR" or node.is_missing:
        problems.append(f"{where}:{node.start_point[0] + 1}: syntax near {text(node)[:60]!r}")
        return
    line = f"{where}:{node.start_point[0] + 1}"
    if node.type == "navigation_expression" and text(node).startswith("L10n."):
        name = re.match(r"L10n\.(\w+)", text(node))[1]
        parent = node.parent
        called = parent is not None and parent.type == "call_expression" and parent.children[0] == node
        if name not in strings:
            problems.append(f"{line}: no string {name}")
        elif re.fullmatch(r"L10n\.\w+", text(node)):
            count = len(labels(parent)[0]) if called and labels(parent)[0] is not None else None
            if count != strings[name]:
                problems.append(f"{line}: {name} takes {strings[name]} arguments, not {count}")
    if node.type == "call_expression":
        head = text(node.children[0])
        given, trailing = labels(node)
        if given is not None:
            method = re.fullmatch(r"\s*(?:\$0|engine)\.(\w+)", head)
            # EngineClient and continuations have a method of the same name.
            other = given in ([None], ["returning"])
            if method and method[1] in methods and not trailing and not other:
                check_labels(line, method[1], given, methods[method[1]])
            elif re.fullmatch(r"\$0\.(\w+)", head) and method[1] not in methods and node.parent.type in ("try_expression", "await_expression"):
                problems.append(f"{line}: the engine has no {method[1]}")
            elif head in records and not trailing:
                check_labels(line, head, given, records[head])
    for child in node.children:
        walk(child, where)


files = [f for f in ROOT.rglob("*.swift") if "Generated" not in f.parts]
for file in sorted(files):
    tree = parser.parse(file.read_bytes())
    walk(tree.root_node, file.relative_to(ROOT).as_posix())
if problems:
    sys.exit("\n".join(problems))
print(f"{len(files)} Swift files, nothing found")
