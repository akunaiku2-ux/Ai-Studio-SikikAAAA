import tempfile
import unittest
from pathlib import Path

from check_native_boundaries import violations


class BoundaryTests(unittest.TestCase):
    def test_rejects_forbidden_sources_and_dependency_aliases(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source = root / 'ui/src/main/kotlin/Test.kt'
            source.parent.mkdir(parents=True)
            source.write_text('import android.webkit.WebView\nimport androidx.browser.customtabs.CustomTabsIntent\n')
            catalog = root / 'gradle/ui.versions.toml'
            catalog.parent.mkdir(parents=True)
            catalog.write_text('icons = "androidx.compose.material:material-icons-extended:1"\n')
            self.assertEqual(3, len(violations(root)))
            source.write_text('import androidx.compose.ui.Modifier\n')
            catalog.write_text('[libraries]\n')
            self.assertEqual([], violations(root))

    def test_rejects_extended_icons_gradle_accessor(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            build = root / 'designsystem/build.gradle.kts'
            build.parent.mkdir(parents=True)
            build.write_text('implementation(libs.androidx.compose.material.icons.extended)\n')
            self.assertEqual(1, len(violations(root)))


if __name__ == '__main__':
    unittest.main()
