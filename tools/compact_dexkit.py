"""原本から APK 用の照合データを再生成する。ビルド時は JVM だけで入出力を検証する。"""
import hashlib
import json
import re
from pathlib import Path

APP = Path(__file__).resolve().parents[1] / "app"
SOURCE = APP / "src/dexkit/oneui-dexkit-profiles.json"
RESOURCES = APP / "src/main/resources"


def stable(name):
    return (len(name) >= 4 and any(c.islower() for c in name)
            and not re.fullmatch(r"[a-zA-Z][0-9]+", name))


def compact(profile):
    # 戻り値だけが異なるメソッドも順に残す。索引は参照先のキーを復元するためだけに使う。
    indices = {}
    count = 0
    for owner in profile["classes"]:
        for method in owner["methods"]:
            key = method.pop("key")
            assert key == f"M:{owner['name']}#{method['name']}({','.join(method['params'])})"
            indices[key] = count
            count += 1
            if method["anchors"] or stable(method["name"]) or not (method["ops"] and method["invokes"]):
                del method["ops"], method["invokes"]
    for owner in profile["classes"]:
        for field in owner["fields"]:
            assert field["key"] == f"F:{owner['name']}#{field['name']}"
            del field["key"]
            for kind in ("readers", "writers"):
                # 照合側の allMatched に存在し得ない外部メソッドは対象外。
                keys = field.pop(kind)
                if not stable(field["name"]):
                    refs = [indices[key] for key in keys if key in indices]
                    if refs:
                        field[kind] = refs
    return profile


def main():
    source = SOURCE.read_bytes()
    groups = {}
    for profile in json.loads(source)["profiles"]:
        path = f"dexkit/{profile['sdk']}/{profile['package']}.json"
        groups.setdefault(path, []).append(compact(profile))
    digest = hashlib.sha256()
    for path, profiles in sorted(groups.items()):
        data = json.dumps(profiles, separators=(",", ":"), ensure_ascii=False).encode()
        target = RESOURCES / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
        digest.update(path.encode() + b"\0" + data)
    print("原本の SHA-256", hashlib.sha256(source).hexdigest())
    print("PROFILE_HASH", digest.hexdigest())


if __name__ == "__main__":
    main()
