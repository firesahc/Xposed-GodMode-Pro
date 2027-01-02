"""Run from a full checkout. --smoke only exercises a stock, non-injected emulator."""
import argparse
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import time
import zipfile


ROOT = Path(__file__).resolve().parents[1]
APP = "com.firesahc.xposed.godmodepro"
HOST = APP + ".testtarget"
ENTRY = APP + ".inject.ModuleEntry"
WIN = os.name == "nt"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def run(*args, timeout=60):
    result = subprocess.run(args, stdout=subprocess.PIPE, encoding="utf-8", errors="replace",
                            check=True, timeout=timeout)
    return result.stdout.strip()


def sdk_path():
    properties = ROOT / "local.properties"
    if properties.is_file():
        sdk = re.search(r"^sdk\.dir\s*=\s*(.+)$", properties.read_text("utf-8"), re.M)
        if sdk:
            return Path(sdk[1].strip().replace(r"\:", ":").replace("\\\\", "\\"))
    return Path(os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT") or ".")


# In Kotlin, a template expression switches back to code until its matching brace.
def kotlin_tokens(code, literals):
    syntax = re.compile(r'''//[^\n]*|/\*.*?\*/|'(?:\\.|[^'\\])*'|"""|"|[{}]''', re.S)
    strings = {'"': re.compile(r'\\.|"|\$\{'), '"""': re.compile(r'"""|\$\{')}

    def expression(start, template):
        parts = []
        depth = 0
        while match := syntax.search(code, start):
            parts.append(code[start:match.start()])
            token, start = match[0], match.end()
            if token == '{':
                depth += 1
            elif token == '}':
                if template and depth == 0:
                    return ' '.join(parts), start
                depth -= 1
            elif token in strings:
                begin = start
                while marker := strings[token].search(code, start):
                    start = marker.end()
                    if marker[0] == token:
                        literals.append(code[begin:marker.start()])
                        break
                    if marker[0] == '${':
                        body, start = expression(start, True)
                        parts.append(body)
        return ' '.join(parts + [code[start:]]), len(code)

    return expression(0, False)[0]


def source_tokens(relative, code):
    # Keep file literals separate from executable code: examples in comments are not calls.
    literals = []

    def mask(match):
        token = match[0]
        if token.startswith('"'):
            literals.append(token.strip('"'))
        return ' '

    if relative.endswith('.kt') and '${' in code:
        body = kotlin_tokens(code, literals)
    else:
        body = re.sub(r'''//[^\n]*|/\*.*?\*/|""".*?"""|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*' ''',
                      mask, code, flags=re.S | re.X)
    body = re.sub(r'\s*(::|\??\.)\s*', lambda m: m[1].lstrip('?'), body)
    if relative.endswith('.kt'):
        body = body.replace('`', '')
    return body, literals


# Only explicit project references are checked here. This is not a call graph.
PROJECT_DEPS = {
    'rule': ('rule',),
    'runtime.observation': ('runtime.observation', 'rule'),
    'runtime.matching': ('runtime.matching', 'runtime.observation', 'rule'),
    'runtime.execution': ('runtime.execution', 'runtime.matching', 'runtime.observation', 'rule'),
    'ipc': ('ipc', 'rule', 'preview'),
    'preview': ('preview',),
}


def check_dependencies(source, relative, code):
    body, _ = source_tokens(relative, code)
    package = re.search(r'\bpackage\s+([\w.]+)', body)
    declared = package[1].removeprefix(APP + '.') if package else ''
    path = relative.replace('/', '.')
    for owner, allowed in PROJECT_DEPS.items():
        if not (path.startswith(owner + '.') or declared == owner or declared.startswith(owner + '.')):
            continue
        for dependency in re.findall(r'\b' + re.escape(APP) + r'\.([\w.*]+)', body):
            require(any(dependency == name or dependency.startswith(name + '.') for name in allowed),
                    f'{owner} cannot depend on {dependency}: {source}')
        if owner not in ('ipc', 'preview'):
            require(not re.search(r'\b(?:android|androidx|de\.robv\.android\.xposed)\.', body),
                    f'{owner} must stay platform independent: {source}')


def check_logging(source, relative, code):
    body, literals = source_tokens(relative, code)
    if relative.endswith('.aidl'):
        if relative not in ('ipc/IAuthority.aidl', 'ipc/ILogIngress.aidl', 'ipc/ILogPolicy.aidl', 'ipc/ILogCheckpoint.aidl'):
            require(not re.search(r'\bILog(?:Ingress|Policy|Checkpoint)\b', body), f'Unexpected diagnostic IPC: {source}')
        return
    if relative.endswith('.kt'):
        for name, alias in re.findall(r'\bimport\s+([\w.]+)\s+as\s+(\w+)', body):
            body = re.sub(rf'\b{re.escape(alias)}\b', lambda _: name, body)
    if relative not in ('diagnostics/store/LogDiagnosticSink.java', 'diagnostics/store/LogWriter.java'):
        require(not re.search(r'\bLogWriter\s*\(|\bLogWriter::new\b|::LogWriter\b', body),
                f'Unexpected log writer: {source}')
    if relative.startswith('diagnostics/') or relative in (
            'authority/DiagnosticRelay.java', 'inject/TargetDiagnosticClient.java'):
        unbounded = (r'\b(?:ConcurrentLinked(?:Queue|Deque)|PriorityBlockingQueue|LinkedTransferQueue)\b'
                     r'|\bLinkedBlocking(?:Queue|Deque)\s*(?:<[^;()]*>)?\s*\(\s*\)'
                     r'|\bExecutors\.(?:newSingleThreadExecutor|newFixedThreadPool|newCachedThreadPool)\b')
        require(not re.search(unbounded, body), f'Unbounded diagnostic queue: {source}')
        require(not re.search(r'\b(?:ruleWorker|rulesWorker|ruleExecutor|rulesExecutor)\b', body),
                f'Diagnostics must not use the rule worker: {source}')
        require(not re.search(r'\.(?:getMessage|getLocalizedMessage|getText|getContentDescription|'
                              r'stackTraceToString)\s*\(|\.(?:message|localizedMessage)\b', body),
                f'Raw diagnostic content: {source}')
        sensitive = {'text', 'viewtext', 'contentdescription', 'password', 'token', 'authorization',
                     'exceptionmessage', 'message', 'stacktrace', 'screenshot'}
        require(not any(text.lower().replace('_', '') in sensitive for text in literals),
                f'Sensitive diagnostic field: {source}')
    if relative not in ('inject/TargetEntry.java', 'authority/DiagnosticRelay.java', 'manager/GodModeApplication.java'):
        require(not re.search(r'\bDiagnosticRuntime(?:\.|::)install\b', body),
                f'Unexpected diagnostic installation: {source}')
    if relative not in ('authority/Authority.java', 'authority/DiagnosticRelay.java',
                        'inject/TargetDiagnosticClient.java', 'diagnostics/core/RemoteEvents.java',
                        'diagnostics/store/LogIngestService.java'):
        require(not re.search(r'\bILog(?:Ingress|Policy|Checkpoint)\b', body), f'Unexpected diagnostic IPC: {source}')
    if relative != 'diagnostics/core/DiagnosticRuntime.java':
        output = (r'\bandroid\.util\.(?:Log|Slog)\b|\b(?:Log|Slog)(?:\.|::)(?:v|d|i|w|e|wtf|println)\b'
                  r'|\bXposedBridge(?:\.|::)(?:log\b|\*)|\bSystem\.(?:out|err)\b'
                  r'|\bprintStackTrace\s*\(|::printStackTrace\b')
        if relative.endswith('.kt'):
            output += r'|(?<![\w.])(?:kotlin\.io\.)?print(?:ln)?\s*\(|::print(?:ln)?\b'
        require(not re.search(output, body), f'Platform logging belongs in DiagnosticRuntime: {source}')
    if relative.startswith(('authority/', 'inject/', 'runtime/', 'platform/', 'rule/', 'diagnostics/core/')):
        require(not re.search(r'\bdiagnostics\.store\b', body),
                f'Manager diagnostic storage is off limits: {source}')
    if not relative.startswith('diagnostics/store/'):
        log_path = r'(?:^|/)diagnostics(?:/|$)|(?:^|/)crash\.pending\b|\.(?:jsonl|log)(?:\.|$)'
        writes = (r'\b(?:FileOutputStream|FileWriter|RandomAccessFile|openFileOutput|FileChannel\.open|'
                  r'Files\.(?:write\w*|newOutputStream|newBufferedWriter)|writeText|appendText|'
                  r'writeBytes|appendBytes|outputStream|bufferedWriter|printWriter|File\.createTempFile)\s*\(')
        owns_files = relative.startswith(('diagnostics/', 'inject/', 'runtime/', 'authority/', 'platform/')) or any(
            re.search(log_path, text) for text in literals)
        require(not (owns_files and re.search(writes, body)) and not any(
            re.search(r'(?:^|/)diagnostics/v\d+\b|(?:^|/)crash\.pending\b|/data/misc/godmode/', text)
            for text in literals), f'Log files belong in diagnostics/store/: {source}')


def check_imports():
    for variant in ("main", "debug", "release"):
        for language in ("java", "kotlin", "aidl"):
            check_source_tree(Path("app/src", variant, language))


def check_compose(source, relative, code):
    overlay = relative.startswith("manager/overlay/")
    if not relative.startswith("manager/") or (overlay and not relative.startswith("manager/overlay/ui/")):
        require(not re.search(r"^\s*import\s+(?:static\s+)?androidx\.(?:activity\.)?compose\.", code, re.M),
                f"Compose belongs only in the manager UI: {source}")


def check_editor_text(source, relative, code):
    # Host values are data. UI text belongs in resources, including error notices.
    _, literals = source_tokens(relative, code)
    require(not any(re.search(r'[\u3400-\u9fff]', value) for value in literals),
            f"Move user text to resources and use typed business results: {source}")
    if relative.startswith(('runtime/editor/', 'inject/')):
        require(not set(literals).intersection({'message', 'messageKind', 'titleState', 'matchedTitle'}),
                f"Send structured editor facts instead of display fields: {source}")


def check_source_tree(base):
    for source in (*base.rglob("*.java"), *base.rglob("*.kt"), *base.rglob("*.aidl")):
        code = source.read_text("utf-8")
        path = source.relative_to(base).as_posix()
        relative = path.removeprefix(APP.replace(".", "/") + "/")
        check_dependencies(source, relative, code)
        check_logging(source, relative, code)
        check_editor_text(source, relative, code)
        if not relative.startswith(("inject/", "platform/xposed/")):
            require(not re.search(r"^\s*import\s+(?:static\s+)?de\.robv\.android\.xposed\.", code, re.M),
                    f"Xposed imports must stay inside inject/ or platform/xposed/: {source}")
        check_compose(source, relative, code)


def versions():
    require(run("git", "rev-parse", "--is-shallow-repository") == "false", "Need full Git history")
    count = int(run("git", "rev-list", "--count", "HEAD"))
    source = Path("app/build.gradle.kts").read_text("utf-8")
    match = re.search(r'(?m)^val versionBaseline\s*=\s*"([^"]+)"', source)
    require(match, "Missing version baseline")
    baseline = match[1]
    tag = ""
    if run("git", "tag", "--points-at", "HEAD", "--list", "v*"):
        tag = run("git", "describe", "--exact-match", "--tags", "--match", "v*", "HEAD")
    return count, version_pattern(baseline, tag, not run("git", "status", "--porcelain"))


def version_pattern(baseline, tag, clean):
    if tag and clean:
        require(tag == "v" + baseline, f"Tag {tag} disagrees with baseline {baseline}")
        return re.escape(baseline)
    return re.escape(baseline) + r"-dev-\d{8}\.\d{4}"


def dex_classes(data):
    # Read DEX class_defs, not strings: a compileOnly type can still be referenced.
    strings, _, types = struct.unpack_from("<III", data, 60)
    count, offset = struct.unpack_from("<II", data, 96)
    for pos in range(offset, offset + count * 32, 32):
        index = struct.unpack_from("<I", data, pos)[0]
        name = struct.unpack_from("<I", data, types + index * 4)[0]
        start = struct.unpack_from("<I", data, strings + name * 4)[0]
        while data[start] & 0x80:
            start += 1
        yield data[start + 1:data.index(b"\0", start + 1)]


def check_module(apk):
    with zipfile.ZipFile(apk) as archive:
        classes = {item for filename in archive.namelist() if re.fullmatch(r"classes\d*\.dex", filename)
                   for item in dex_classes(archive.read(filename))}
        require(classes, f"No classes in {apk}")
        for prefix in ("de.robv.android.xposed", HOST):
            path = ("L" + prefix.replace(".", "/") + "/").encode()
            require(not any(c.startswith(path) for c in classes), f"Packaged {prefix} in {apk}")
        require("assets/xposed_init" in archive.namelist(), f"Missing Xposed entry asset in {apk}")
        require(archive.read("assets/xposed_init").decode().strip() == ENTRY, "Invalid Xposed entry")
        require(("L" + ENTRY.replace(".", "/") + ";").encode() in classes,
                f"Missing Xposed entry class in {apk}")


def artifact(sdk, module, variant, package, version=None):
    folder = Path(module, "build/outputs/apk", variant)
    meta = json.loads((folder / "output-metadata.json").read_text("utf-8"))
    require(meta["applicationId"] == package, f"Wrong application in {folder}")
    element, = meta["elements"]
    apk = folder / element["outputFile"]
    require(apk.is_file() and apk.resolve().parent == folder.resolve(), f"Invalid APK path: {apk}")
    badging = run(sdk / "build-tools/36.0.0" / ("aapt.exe" if WIN else "aapt"), "dump", "badging", apk)
    fields = dict(re.findall(r"(\w+)='([^']*)'", badging.splitlines()[0]))
    require(fields["name"] == package, f"Wrong package in {apk}")
    if version:
        count, pattern = version
        name = fields["versionName"]
        require(count == int(fields["versionCode"]) == element["versionCode"], f"Wrong versionCode: {apk}")
        require(name == element["versionName"] and re.fullmatch(pattern, name), f"Wrong versionName: {apk}")
        filename = f"GodMode-Pro-v{name}-{variant}"
        suffixes = (".apk", "-unsigned.apk") if variant == "release" else (".apk",)
        require(apk.name in [filename + suffix for suffix in suffixes], f"Unexpected APK name: {apk}")
        check_module(apk)
        manifest = run(sdk / "build-tools/36.0.0" / ("aapt.exe" if WIN else "aapt"),
                       "dump", "xmltree", apk, "AndroidManifest.xml")
        tile = APP + ".manager.tile.EditorTileService"
        service = next((block for block in re.split(r"\n\s*E: service ", manifest) if tile in block), "")
        require("android.permission.BIND_QUICK_SETTINGS_TILE" in service
                and "android.service.quicksettings.action.QS_TILE" in service
                and re.search(r"android:exported\([^)]*\)=\(type 0x12\)0xffffffff", service),
                f"Missing or inaccessible quick settings tile in {apk}")
    print(f"Verified {package}: {apk.name}")
    return apk


def smoke(sdk, apks):
    adb = sdk / "platform-tools" / ("adb.exe" if WIN else "adb")
    require(run(adb, "shell", "getprop", "ro.kernel.qemu") == "1",
            "Smoke installs debug APKs on an emulator only. Select one via ANDROID_SERIAL.")
    print("Stock emulator, API", run(adb, "shell", "getprop", "ro.build.version.sdk"))
    for apk in apks:
        print(run(adb, "install", "-r", "-t", apk))
    result = run(adb, "shell", "am", "instrument", "-w",
                 APP + ".test/" + APP + ".diagnostics.store.DiagnosticSmoke", timeout=90)
    reports = Path("app/build/reports")
    reports.mkdir(parents=True, exist_ok=True)
    (reports / "diagnostic-smoke.txt").write_text(result, encoding="utf-8")
    print(result)
    require("effects=passed" in result and "diagnostics=passed" in result
            and "transfer=passed" in result and "INSTRUMENTATION_CODE: -1" in result,
            "Manager diagnostics, rule transfer or element effects smoke did not pass")
    for package, activity in ((APP, ".manager.MainActivity"), (HOST, ".MainActivity")):
        component = f"{package}/{activity}"
        print(run(adb, "shell", "am", "start", "-W", "-n", component))
        for _ in range(30):
            dump = run(adb, "shell", "dumpsys", "activity", "activities")
            if any("resumedactivity" in line.lower() and component in line for line in dump.splitlines()):
                print("RESUMED", component)
                break
            time.sleep(0.25)
        else:
            raise SystemExit(f"Foreground precondition failed: {component}")
    report = Path("test-target/build/reports")
    report.mkdir(parents=True, exist_ok=True)
    result = run(adb, "shell", "am", "instrument", "-w", "-e", "class",
                 HOST + ".HostSmokeTest",
                 HOST + ".test/android.test.InstrumentationTestRunner", timeout=120)
    (report / "host-smoke.txt").write_text(result, encoding="utf-8")
    print(result)
    require(re.search(r"(?m)^OK \(2 tests?\)\s*$", result), "Host smoke did not pass")
    result = run(adb, "shell", "am", "instrument", "-w", "-e", "class",
                 HOST + ".DescendantHostTest",
                 HOST + ".test/android.test.InstrumentationTestRunner", timeout=120)
    (report / "descendant-host-smoke.txt").write_text(result, encoding="utf-8")
    print(result)
    require(re.search(r"(?m)^OK \(1 tests?\)\s*$", result), "Descendant host smoke did not pass")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", type=Path, default=sdk_path())
    parser.add_argument("--skip-build", action="store_true", help="Inspect existing APKs only")
    parser.add_argument("--smoke", action="store_true", help="Install APKs on a stock emulator and run smoke")
    args = parser.parse_args()
    sdk = args.sdk.resolve()
    os.chdir(ROOT)
    check_imports()
    version = versions()
    if not args.skip_build:
        subprocess.run([sys.executable, "-B", "scripts/test_versions.py"], check=True)
        subprocess.run([sys.executable, "-B", "scripts/test_logging.py"], check=True)
        subprocess.run([sys.executable, "-B", "scripts/test_dependencies.py"], check=True)
        subprocess.run([sys.executable, "-B", "scripts/test_ui.py"], check=True)
        env = dict(os.environ, ANDROID_HOME=str(sdk))
        subprocess.run(["gradlew.bat" if WIN else "./gradlew",
                        ":app:testDebugUnitTest", ":app:lintDebug", ":test-target:lintDebug",
                        ":app:assembleDebug", ":app:assembleRelease", ":app:assembleDebugAndroidTest",
                        ":test-target:assembleDebug", ":test-target:assembleDebugAndroidTest"],
                       env=env, check=True)
    app = artifact(sdk, "app", "debug", APP, version)
    artifact(sdk, "app", "release", APP, version)
    manager_tests = artifact(sdk, "app", "androidTest/debug", APP + ".test")
    host = artifact(sdk, "test-target", "debug", HOST)
    tests = artifact(sdk, "test-target", "androidTest/debug", HOST + ".test")
    if args.smoke:
        smoke(sdk, [app, manager_tests, host, tests])


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.SubprocessError) as error:
        sys.exit(str(error))
