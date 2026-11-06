#!/usr/bin/env python3
import argparse
import base64
import gzip
import json
import sys


PREFIX = "BVDIAG1:"


def decode_bvdiag(text: str) -> dict:
    text = text.strip().lstrip("\ufeff")
    if not text.startswith(PREFIX):
        raise ValueError(f"diagnostic text must start with {PREFIX}")

    payload = text[len(PREFIX):]
    payload += "=" * (-len(payload) % 4)
    compressed = base64.urlsafe_b64decode(payload.encode("ascii"))
    raw = gzip.decompress(compressed)
    return json.loads(raw.decode("utf-8"))


def main() -> int:
    parser = argparse.ArgumentParser(description="Decode BV playback diagnostic QR text.")
    parser.add_argument("input", nargs="?", help="BVDIAG1 text or a file containing it")
    parser.add_argument("-o", "--output", help="Write decoded JSON to this file")
    args = parser.parse_args()

    if args.input:
        try:
            with open(args.input, "r", encoding="utf-8") as fp:
                text = fp.read()
        except OSError:
            text = args.input
    else:
        text = sys.stdin.read()

    data = decode_bvdiag(text)
    output = json.dumps(data, ensure_ascii=False, indent=2)
    if args.output:
        with open(args.output, "w", encoding="utf-8") as fp:
            fp.write(output)
            fp.write("\n")
    else:
        print(output)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
