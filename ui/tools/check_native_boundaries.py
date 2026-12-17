#!/usr/bin/env python3
"""Reject forbidden UI APIs and direct dependency declarations without resolving Gradle."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
SOURCE_PATTERNS = (
    re.compile(r'\bandroid\s*\.\s*webkit\b'),
    re.compile(r'\bandroidx\s*\.\s*browser\s*\.\s*customtabs\b'),
)
DEPENDENCY_PATTERN = re.compile(r'material[-_.]icons[-_.]extended', re.IGNORECASE)


def violations(root: Path) -> list[str]:
    result = []
    for module in ('ui', 'designsystem'):
        src = root / module / 'src'
        for path in sorted(src.rglob('*')):
            if path.is_file() and path.suffix in ('.kt', '.java', '.kts'):
                for number, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
                    if any(pattern.search(line) for pattern in SOURCE_PATTERNS):
                        result.append(f'{path.relative_to(root)}:{number}: forbidden UI API')
    for path in (root / 'ui/build.gradle.kts', root / 'designsystem/build.gradle.kts',
                 root / 'gradle/ui.versions.toml', root / 'gradle/libs.versions.toml'):
        if path.is_file():
            for number, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
                if DEPENDENCY_PATTERN.search(line):
                    result.append(f'{path.relative_to(root)}:{number}: forbidden icon dependency')
    return result


if __name__ == '__main__':
    found = violations(ROOT)
    print('\n'.join(found) if found else 'Native UI boundary scan passed')
    sys.exit(bool(found))
