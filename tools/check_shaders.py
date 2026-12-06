"""Compile every GLSL shader in the app with glslangValidator.

The shaders live in Kotlin (render/Shaders.kt) as `const val NAME_VS` / `NAME_FS`, each
built from raw strings and shared snippets joined with `+`
(for example `const val X_FS = HEAD + NOISE_GLSL + <raw string>`). A mistake in one only shows up on a
phone, as a crash at start-up, so CI assembles them the way Kotlin would and compiles
them here first. Run from the repository root:

    python3 tools/check_shaders.py            compile them all
    python3 tools/check_shaders.py --dump DIR  also write the assembled sources to DIR
"""
import pathlib
import re
import subprocess
import sys
import tempfile

SOURCE = pathlib.Path("app/src/main/java/jetsim/render/Shaders.kt")
DECL = re.compile(r"(?:private\s+)?const val (\w+)\s*=\s*")


def parse_constants(text: str) -> dict:
    """Every `const val NAME = part + part + ...`, where a part is a raw string or a name."""
    raw = {}
    for m in DECL.finditer(text):
        pos = m.end()
        parts = []
        while True:
            while text[pos].isspace():
                pos += 1
            if text.startswith('"""', pos):
                end = text.index('"""', pos + 3)
                parts.append(("str", text[pos + 3:end]))
                pos = end + 3
            else:
                ident = re.match(r"\w+", text[pos:])
                if not ident:
                    raise SystemExit(f"Can't read the value of {m.group(1)} near: {text[pos:pos + 40]!r}")
                parts.append(("ref", ident.group(0)))
                pos += ident.end()
            rest = re.match(r"\s*\+", text[pos:])
            if not rest:
                break
            pos += rest.end()
        raw[m.group(1)] = parts

    resolved = {}

    def value(name, seen=()):
        if name in resolved:
            return resolved[name]
        if name in seen or name not in raw:
            raise SystemExit(f"Unknown or circular shader constant: {name}")
        out = "".join(v if kind == "str" else value(v, seen + (name,)) for kind, v in raw[name])
        resolved[name] = out
        return out

    return {name: value(name) for name in raw}


def main() -> int:
    dump = None
    if len(sys.argv) > 2 and sys.argv[1] == "--dump":
        dump = pathlib.Path(sys.argv[2])
        dump.mkdir(parents=True, exist_ok=True)
    text = SOURCE.read_text(encoding="utf-8")
    constants = parse_constants(text)
    shaders = [(n, v) for n, v in constants.items() if n.endswith("_VS") or n.endswith("_FS")]
    if not shaders:
        print(f"No shaders found in {SOURCE}; the pattern no longer matches.")
        return 1
    failed = 0
    with tempfile.TemporaryDirectory() as tmp:
        for name, body in shaders:
            if "$" in body:
                print(f"{name}: contains '$', which Kotlin would treat as a string template")
                failed += 1
                continue
            if not body.startswith("#version 300 es"):
                print(f"{name}: must start with '#version 300 es'")
                failed += 1
                continue
            suffix = ".vert" if name.endswith("_VS") else ".frag"
            path = pathlib.Path(tmp) / (name + suffix)
            path.write_text(body, encoding="utf-8")
            if dump:
                (dump / (name + suffix)).write_text(body, encoding="utf-8")
            result = subprocess.run(["glslangValidator", str(path)], capture_output=True, text=True)
            if result.returncode != 0:
                failed += 1
                print(f"FAILED {name}\n{result.stdout}{result.stderr}")
            else:
                print(f"ok     {name}")
    print(f"{len(shaders) - failed} of {len(shaders)} shaders compile")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
