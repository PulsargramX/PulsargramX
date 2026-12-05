"""Describe user-facing client changes for release notes."""

HEADING = "Public client changes:"
CLIENT_PREFIXES = ("app/src/main/", "app/jni/", "app/thirdparty/",
                   "tdlib/", "tgcalls/", "vkryl/", "extension/")


def client_path(name):
  if not (name.startswith(CLIENT_PREFIXES) or name in ("tdlib", "tgcalls")):
    return False
  parts = name.lower().split("/")
  if any(part in ("test", "tests", "scripts", "docs", "doc", ".github") for part in parts):
    return False
  return not (name.endswith((".md", ".gradle", ".gradle.kts", ".properties", ".cmake")) or
              parts[-1] in ("cmakelists.txt", "makefile"))


def summarize_paths(paths):
  """Describe affected features when no commit title describes a change."""
  changes = []
  for path in sorted(paths):
    if not client_path(path):
      continue
    name = path.lower()
    if "forum" in name or "topic" in name:
      change = "Improve forum topics and message previews"
    elif any(word in name for word in ("keyboard", "rootframelayout", "input", "ime/")):
      change = "Improve keyboard and input panel behavior"
    elif "sticker" in name or "emoji" in name:
      change = "Improve stickers and emoji"
    elif "poll" in name:
      change = "Improve polls"
    elif any(word in name for word in ("camera", "media", "video", "photo", "gallery")):
      change = "Improve media viewing and sharing"
    elif "notification" in name:
      change = "Improve notifications"
    elif "call" in name:
      change = "Improve voice and video calls"
    elif "chat" in name or "message" in name:
      change = "Improve chats and messaging"
    elif any(word in name for word in ("settings", "theme", "lang", "/res/")):
      change = "Improve interface and settings"
    else:
      change = "Improve client reliability and compatibility"
    if change not in changes:
      changes.append(change)
  return changes


def message_changes(message):
  """Only the exporter-owned section is a changelog; other message text is ignored."""
  lines = message.splitlines()
  if HEADING not in lines:
    return None
  changes = []
  for line in lines[lines.index(HEADING) + 1:]:
    if not line.startswith("- "):
      break
    change = line[2:].strip()
    if change and change not in changes:
      changes.append(change)
  return changes
