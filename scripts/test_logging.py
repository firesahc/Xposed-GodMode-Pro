import unittest

from sample_logging import frames, summarize
from verify import check_logging


class LoggingBoundaryTest(unittest.TestCase):
    def test_aliases_and_references(self):
        for code in ('import kotlin.io.println as trace\ntrace(msg)',
                     'import diagnostics.core.DiagnosticRuntime as D\nD :: install',
                     'import java.io.FileWriter as Writer\nWriter(path)',
                     'import de.robv.android.xposed.XposedBridge as B\nB :: log',
                     'Throwable :: printStackTrace', 't?.printStackTrace()', '::println',
                     'LogWriter(root, config)', 'LogWriter::new'):
            with self.subTest(code=code), self.assertRaises(SystemExit):
                check_logging('example', 'inject/Example.kt', code)

    def test_pipeline_limits(self):
        for code in ('new LinkedBlockingQueue<Event>()', 'ConcurrentLinkedQueue<Event>()',
                     'Executors.newFixedThreadPool(2)', 'ruleWorker.execute(task)',
                     'event.put("view_text", value)', 'event.put("token", value)',
                     'event.add(error.getMessage())', 'event.add(error.message)'):
            with self.subTest(code=code), self.assertRaises(SystemExit):
                check_logging('example', 'diagnostics/core/Example.kt', code)
        check_logging('example', 'diagnostics/core/Example.kt',
                      'LinkedBlockingQueue<Event>(64) // error.message')

    def test_aidl(self):
        check_logging('example', 'ipc/IAuthority.aidl', 'ILogIngress openDiagnostics();')
        with self.assertRaises(SystemExit):
            check_logging('example', 'ipc/ITarget.aidl', 'void connect(ILogPolicy policy);')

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


class FrameSamplingTest(unittest.TestCase):
    def test_rolling_windows_and_invalid_frames(self):
        dump = ('Flags,IntendedVsync,Vsync,FrameCompleted,\n'
                '0,100,120,1000100,\n1,100,120,9000000,\n'
                '0,200,210,9223372036854775807,\n0,400,410,300,\n0,500,')
        samples = set(frames(dump))
        self.assertEqual(len(samples), 1)
        samples.update(frames(dump + '\n0,600,610,3000600,'))
        self.assertEqual(summarize(samples), {'p50_ms': 1, 'p95_ms': 3})
        with self.assertRaises(SystemExit):
            summarize([])


if __name__ == '__main__':
    unittest.main()
