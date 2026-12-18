"""Regenerate the five small, synthetic debug-only catalog image fixtures."""
from pathlib import Path
import struct
import zlib

OUTPUT = Path(__file__).resolve().parents[1] / "src/debug/res/raw"
SIZES = {
    "square": (320, 320),
    "portrait": (240, 320),
    "landscape": (320, 240),
    "tall": (180, 320),
    "wide": (320, 180),
}


def chunk(kind: bytes, data: bytes) -> bytes:
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)


def render(width: int, height: int) -> bytes:
    raw = bytearray()
    for y in range(height):
        raw.append(0)  # PNG scanline filter: none.
        for x in range(width):
            triangle = abs((x / width * 2.4) % 2 - 1)
            ridge = int(height * (0.63 - 0.18 * triangle))
            foreground = int(height * (0.78 - 0.10 * ((x / width * 1.5) % 1)))
            sun = (x - width * 0.74) ** 2 + (y - height * 0.23) ** 2 < (min(width, height) * 0.10) ** 2
            color = (235, 238, 226)
            if sun:
                color = (210, 172, 92)
            if y >= ridge:
                color = (128, 164, 141)
            if y >= foreground:
                color = (47, 92, 73)
            raw.extend(color)
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b"")


def main() -> None:
    OUTPUT.mkdir(parents=True, exist_ok=True)
    for name, (width, height) in SIZES.items():
        (OUTPUT / f"catalog_image_{name}.png").write_bytes(render(width, height))


if __name__ == "__main__":
    main()
