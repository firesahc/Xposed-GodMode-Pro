import unittest

from verify import check_logging


class LoggingBoundaryTest(unittest.TestCase):
    def test_rejects_direct_output(self):
        for code in ('println(msg)', 'kotlin.io.print(msg)', 'Log.e(tag, msg)',
                     'XposedBridge.log(t)', 'System.err.println(msg)', 't.printStackTrace()'):
            with self.subTest(code=code), self.assertRaises(SystemExit):
                check_logging('example', 'manager/Screen.kt', code)

    def test_rejects_storage_and_transport_outside_owners(self):
        for code in ('File(path).appendText(msg)', 'import diagnostics.store.LogWriter',
                     'DiagnosticRuntime.install(sink)', 'val client: ILogIngress'):
            with self.subTest(code=code), self.assertRaises(SystemExit):
                check_logging('example', 'runtime/Example.kt', code)

    def test_allows_owners_and_non_executable_examples(self):
        check_logging('example', 'manager/Screen.kt', '// println(x)\nval text = "Log.e(tag, msg)"')
        check_logging('example', 'diagnostics/store/LogWriter.java', 'FileChannel.open(path)')
        check_logging('example', 'authority/DiagnosticRelay.java', 'DiagnosticRuntime.install(this)')


if __name__ == '__main__':
    unittest.main()
