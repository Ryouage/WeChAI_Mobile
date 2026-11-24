#!/usr/bin/env python3
"""把 plugin/WeChatAI 打包成可导入 WAuxiliary 的 zip（解压后为 WeChatAI/ 目录）。"""
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "plugin", "WeChatAI")
OUT_DIR = os.path.join(ROOT, "dist")
def read_version():
    info = os.path.join(SRC, "info.prop")
    try:
        for line in open(info, encoding="utf-8"):
            if line.strip().startswith("version"):
                return line.split("=", 1)[1].strip()
    except Exception:
        pass
    return "1.0.0"


VERSION = read_version()


def main():
    if not os.path.isdir(SRC):
        print("plugin directory not found:", SRC)
        return 1
    os.makedirs(OUT_DIR, exist_ok=True)
    out = os.path.join(OUT_DIR, f"WeChatAI-Plugin-{VERSION}.zip")
    count = 0
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for base, _, files in os.walk(SRC):
            for name in files:
                full = os.path.join(base, name)
                rel = os.path.relpath(full, SRC)
                arc = os.path.join("WeChatAI", rel).replace("\\", "/")
                z.write(full, arc)
                count += 1
    print(f"built {out} ({count} files)")
    return 0


if __name__ == "__main__":
    sys.exit(main())