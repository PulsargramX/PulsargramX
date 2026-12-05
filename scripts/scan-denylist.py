#!/usr/bin/env python3
"""Check sources, history and release APKs for denylisted text without displaying matches."""

import argparse
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parent.parent
SECRET_PATHS = ("local.properties", "keystore.properties", "release.keystore",
                ".github/github-secrets.txt", "app/google-services.json")


def needles(patterns):
  return [encoded.lower() for pattern in patterns if pattern.strip()
          for encoded in (pattern.strip().encode("utf-8"), pattern.strip().encode("utf-16-le"))]


def scan(data, patterns, location):
  lower = data.lower()
  if any(pattern in lower for pattern in needles(patterns)):
    raise ValueError(f"Denylisted text found in {location}")


def scan_elf(data, patterns, location):
  """Scan ELF bytes while avoiding matches split across Itanium ABI name boundaries."""
  lower = data.lower()
  length_matches = list(re.finditer(rb"([0-9]+)", lower))
  for pattern in needles(patterns):
    start = 0
    while (position := lower.find(pattern, start)) >= 0:
      end = position + len(pattern)
      split_name = False
      for length_match in length_matches:
        name_start = length_match.end()
        name_end = name_start + int(length_match.group(1))
        if name_start < position < name_end < end:
          mangled_start = lower.rfind(b"_z", max(0, length_match.start() - 256),
                                      length_match.start())
          name = lower[name_start:name_end]
          next_code = lower[name_end:name_end + 1]
          mangled_prefix = lower[mangled_start:name_start] if mangled_start >= 0 else b""
          if (mangled_start >= 0 and re.fullmatch(rb"[a-z0-9_]+", mangled_prefix) and
              len(name) == name_end - name_start and
              re.fullmatch(rb"[a-z_][a-z0-9_]*", name) and
              next_code in b"eijmnstuvwxyz"):
            split_name = True
            break
      if not split_name:
        raise ValueError(f"Denylisted text found in {location}")
      start = end


def check_history(root, patterns=()):
  head = subprocess.run(["git", "-C", str(root), "rev-parse", "--verify", "HEAD"],
                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
  if head.returncode:
    return
  history = subprocess.check_output([
    "git", "-C", str(root), "log", "--all", "--format=%an%x00%ae%x00%cn%x00%ce%x00%B%x00"
  ])
  scan(history, patterns, "commit authors, emails or messages")


def tracked_files(root):
  entries = subprocess.check_output(["git", "-C", str(root), "ls-files", "--stage", "-z"])
  for entry in filter(None, entries.decode().split("\0")):
    metadata, name = entry.split("\t", 1)
    if not metadata.startswith("160000 "):
      yield name


def check_file(root, name, patterns):
  if name in SECRET_PATHS or name.endswith((".jks", ".keystore", ".p12")):
    raise ValueError(f"Signing or local configuration is tracked: {name}")
  scan(name.encode(), patterns, "a tracked filename")
  path = root / name
  if path.is_symlink():
    data = os.readlink(path).encode()
  elif path.is_file():
    data = path.read_bytes()
  else:
    return False
  scan(data, patterns, name)
  return True


def check_source(root, patterns=()):
  checked = sum(check_file(root, name, patterns) for name in tracked_files(root))
  check_history(root, patterns)
  print(f"Verified {checked} source files")


def check_apk(apk, build_tools, patterns=()):
  badging = subprocess.check_output([str(build_tools / "aapt2"), "dump", "badging", str(apk)])
  certificate = subprocess.check_output([
    str(build_tools / "apksigner"), "verify", "--print-certs", str(apk)
  ])
  scan(badging + certificate, patterns, "APK metadata or signing certificate")
  with ZipFile(apk) as archive:
    for entry in archive.infolist():
      scan(entry.filename.encode(), patterns, "an APK entry name")
      data = archive.read(entry)
      if data.startswith(b"\x7fELF"):
        scan_elf(data, patterns, entry.filename)
      else:
        scan(data, patterns, entry.filename)
  print("Verified APK contents")


def load_patterns(denylist=None):
  patterns = os.environ.get("RELEASE_DENYLIST", "").splitlines()
  if denylist:
    patterns.extend(Path(denylist).read_text().splitlines())
  return patterns


def main(argv=None):
  parser = argparse.ArgumentParser(description=__doc__, epilog=(
    "Patterns come from the RELEASE_DENYLIST environment variable, one per line, "
    "and from --denylist. Matched text is never printed."))
  parser.add_argument("--source", action="store_true")
  parser.add_argument("--project-root", type=Path, default=ROOT)
  parser.add_argument("--apk", type=Path)
  parser.add_argument("--build-tools", type=Path)
  parser.add_argument("--denylist", type=Path, help="file with additional patterns")
  args = parser.parse_args(argv)
  if not args.source and not args.apk:
    parser.error("Choose --source and/or --apk")
  patterns = load_patterns(args.denylist)
  if args.source:
    check_source(args.project_root.resolve(), patterns)
  if args.apk:
    if not args.build_tools:
      parser.error("--apk requires --build-tools")
    check_apk(args.apk, args.build_tools, patterns)


if __name__ == "__main__":
  try:
    main()
  except (ValueError, OSError, subprocess.CalledProcessError) as error:
    print(f"Check failed: {error}", file=sys.stderr)
    sys.exit(1)
