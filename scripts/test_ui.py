import unittest

from verify import check_compose, check_editor_text


class EditorTextTest(unittest.TestCase):
    def test_literals_only(self):
        path = "runtime/editor/Example.java"
        check_editor_text(path, path, '// "加载中"\nreturn state(EditorNotice.NONE);')
        for code in ('case "加载中":', 'putString("messageKind", "INFO")'):
            with self.assertRaises(SystemExit):
                check_editor_text(path, path, code)


class ComposeBoundaryTest(unittest.TestCase):
    def test_screens(self):
        for path in ("manager/Main.kt", "manager/overlay/ui/EditorToolbar.kt"):
            check_compose(path, path, "import androidx.compose.ui.Modifier")

    def test_non_ui(self):
        for path in ("manager/overlay/EditorService.java", "manager/overlay/EditorWindow.java",
                     "manager/overlay/EditorCommands.java", "manager/overlay/ui2/Screen.kt",
                     "runtime/Target.kt", "authority/System.kt", "inject/Example.java", "rule/Rule.kt"):
            for code in ("import androidx.compose.ui.Modifier", "import androidx.activity.compose.setContent",
                         "import static androidx.compose.ui.Some.member;"):
                with self.subTest(path=path, code=code), self.assertRaises(SystemExit):
                    check_compose(path, path, code)


if __name__ == "__main__":
    unittest.main()
