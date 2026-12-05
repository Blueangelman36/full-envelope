"""Compile every GLSL shader in the app with glslangValidator.

The shaders live in Kotlin raw strings (render/Shaders.kt) as `const val NAME_VS` /
`NAME_FS`. A mistake in one only shows up on a phone, as a crash at start-up, so CI
pulls them out and compiles them here first. Run from the repository root:

    python3 tools/check_shaders.py
"""
import pathlib
import re
import subprocess
import sys
import tempfile

SOURCE = pathlib.Path("app/src/main/java/jetsim/render/Shaders.kt")
PATTERN = re.compile(r'const val (\w+_(VS|FS)) = """(.*?)"""', re.S)


def main() -> int:
    text = SOURCE.read_text(encoding="utf-8")
    shaders = PATTERN.findall(text)
    if not shaders:
        print(f"No shaders found in {SOURCE}; the pattern no longer matches.")
        return 1
    failed = 0
    with tempfile.TemporaryDirectory() as tmp:
        for name, kind, body in shaders:
            if "$" in body:
                print(f"{name}: contains '$', which Kotlin would treat as a string template")
                failed += 1
                continue
            path = pathlib.Path(tmp) / (name + (".vert" if kind == "VS" else ".frag"))
            path.write_text(body, encoding="utf-8")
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
