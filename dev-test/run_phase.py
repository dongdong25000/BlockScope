import json, os, shutil, socket, subprocess, sys, threading

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MC = os.environ.get("MINECRAFT_HOME", os.path.join(os.environ.get("APPDATA", os.path.expanduser("~")), ".minecraft"))
VERSION_DIR = os.path.join(MC, "versions", "1.7.10level")
JAVA = os.path.join(MC, "cache", "java", "jre-legacy", "windows-x64", "jre-legacy", "bin", "java.exe")
LIBS = os.path.join(MC, "libraries")
DEV_TEST = os.path.join(HERE, "dev-test")
NEVERMINE_SRC = os.path.join(VERSION_DIR, "mods", "Nevermine-2.5(Fix).jar")

phase = sys.argv[1]
run_dir = os.path.join(DEV_TEST, "run-" + phase)
results = os.path.join(DEV_TEST, "results")
mods_dir = os.path.join(run_dir, "mods")
os.makedirs(results, exist_ok=True)
if os.path.isdir(run_dir):
    shutil.rmtree(run_dir)
os.makedirs(mods_dir, exist_ok=True)

log_path = os.path.join(results, "phase-" + phase + "-game.log")
result_path = os.path.join(results, "phase-" + phase + ".txt")
if os.path.isfile(result_path):
    os.remove(result_path)

def put(src, name=None):
    dst = os.path.join(mods_dir, name or os.path.basename(src))
    if os.path.normcase(os.path.abspath(src)) != os.path.normcase(os.path.abspath(dst)):
        shutil.copyfile(src, dst)
    return dst

put(os.path.join(HERE, "build", "libs", "BlockScope-1.7.10-1.0.0.jar"))
put(os.path.join(HERE, "build", "libs", "BlockScopeTestHarness-1.0.0.jar"))
if phase in ("core", "world"):
    if not os.path.isfile(NEVERMINE_SRC):
        sys.exit("Nevermine jar not found: " + NEVERMINE_SRC)
    put(NEVERMINE_SRC, "Nevermine-2.5(Fix).jar")

with open(os.path.join(VERSION_DIR, "1.7.10level.json"), encoding="utf-8") as f:
    data = json.load(f)

cp = [os.path.join(VERSION_DIR, "1.7.10level.jar")]
for lib in data["libraries"]:
    name = lib["name"]
    if name.startswith("optifine:") or "natives" in lib:
        continue
    parts = name.split(":")
    group, artifact, version = parts[0], parts[1], parts[2]
    path = os.path.join(LIBS, *group.split("."), artifact, version, "%s-%s.jar" % (artifact, version))
    if os.path.isfile(path):
        cp.append(path)

for extra in ["launchwrapper-1.12.jar", "asm-all-5.0.3.jar", "forge-1.7.10-10.13.4.1614-1.7.10.jar"]:
    p = os.path.join(HERE, "libs", "dev", extra)
    if os.path.isfile(p) and not any(os.path.normcase(x) == os.path.normcase(p) for x in cp):
        cp.append(p)

proxy_srv = socket.socket()
proxy_srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
proxy_srv.bind(("127.0.0.1", 0))
proxy_srv.listen(100)
proxy_port = proxy_srv.getsockname()[1]

def reject_proxy():
    while True:
        try:
            conn, _ = proxy_srv.accept()
            conn.close()
        except OSError:
            return

threading.Thread(target=reject_proxy, daemon=True).start()

args = [
    JAVA,
    "-Xms1G", "-Xmx3G",
    "-Djava.library.path=" + os.path.join(VERSION_DIR, "natives-windows-x86_64"),
    "-Dblockscope.test.phase=" + phase,
    "-Dblockscope.test.results=" + result_path,
    "-Dblockscope.test.world=blockscope_test_" + phase,
    "-Djava.net.useSystemProxies=false",
    "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=%d" % proxy_port,
    "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=%d" % proxy_port,
    "-cp", ";".join(cp),
    "net.minecraft.launchwrapper.Launch",
    "--username", "BlockScopeTester",
    "--version", "1.7.10level",
    "--gameDir", run_dir,
    "--assetsDir", os.path.join(MC, "assets"),
    "--assetIndex", "1.7.10",
    "--uuid", "00000000000000000000000000000000",
    "--accessToken", "0",
    "--userProperties", "{}",
    "--tweakClass", "cpw.mods.fml.common.launcher.FMLTweaker",
]

print("mods:", sorted(os.listdir(mods_dir)))
print("classpath entries:", len(cp))
print("starting phase", phase)
with open(log_path, "wb") as logf:
    proc = subprocess.Popen(args, cwd=run_dir, stdout=logf, stderr=subprocess.STDOUT)
    try:
        rc = proc.wait(timeout=900)
    except subprocess.TimeoutExpired:
        proc.kill()
        rc = -999
        print("TIMEOUT after 900s")
print("exit code:", rc)
print("game log:", log_path)
if os.path.isfile(result_path):
    print("----- RESULT FILE -----")
    print(open(result_path, encoding="gbk", errors="replace").read())
else:
    print("no result file produced")
