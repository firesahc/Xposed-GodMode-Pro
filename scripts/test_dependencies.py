import unittest

from verify import APP, check_dependencies


class DependencyTest(unittest.TestCase):
    def test_runtime_direction_and_platform(self):
        for path, code in (
                ('rule/R.java', f'import {APP}.ipc.Discovery;'),
                ('runtime/observation/O.kt', f'import {APP}.runtime.matching.IndexedMatcher as Index'),
                ('runtime/matching/M.java', f'import static {APP}.runtime.execution.WindowEffects.*;'),
                ('runtime/matching/M.kt', 'val host: android.view.View'),
                ('runtime/execution/E.java', 'import androidx.annotation.Nullable;'),
                ('runtime/execution/E.java', f'{APP}.manager.MainActivity activity;'),
                ('other/E.kt', f'package {APP}.runtime.execution\nimport {APP}.storage.RuleManager')):
            with self.subTest(path=path, code=code), self.assertRaises(SystemExit):
                check_dependencies('example', path, code)

    def test_ipc_does_not_own_business(self):
        for extension, code in (
                ('java', f'import {APP}.storage.*;'),
                ('kt', f'import {APP}.`manager`.control.ControlClient as Client'),
                ('java', f'{APP}.diagnostics /* comment */ .core.DiagnosticRuntime.emit();'),
                ('aidl', f'import {APP}.storage.RuleManager;')):
            with self.subTest(code=code), self.assertRaises(SystemExit):
                check_dependencies('example', 'ipc/Example.' + extension, code)

    def test_allowed_dependencies_and_examples(self):
        check_dependencies('example', 'runtime/observation/O.java', f'import {APP}.rule.Rule;')
        check_dependencies('example', 'runtime/matching/M.kt',
                           f'import {APP}.runtime.observation.WindowSnapshot as Tree\n'
                           f'val name = "android.view.View" // {APP}.manager.MainActivity')
        check_dependencies('example', 'runtime/execution/E.java', f'import {APP}.runtime.matching.*;')
        check_dependencies('example', 'ipc/P.java',
                           f'import android.os.Bundle; import {APP}.preview.CapturedPreview;')
        check_dependencies('example', 'manager/control/C.java', f'import {APP}.storage.RuleManager;')


if __name__ == '__main__':
    unittest.main()
