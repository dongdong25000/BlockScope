import json, os, shutil, subprocess, sys, threading, time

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
SERVER_JAR = os.path.join(DEV_TEST, "server-dl", "server-1.7.10.jar")
NEVERMINE_SRC = os.path.join(VERSION_DIR, "mods", "Nevermine-2.5(Fix).jar")
MOD_JAR = os.path.join(HERE, "build", "libs", "BlockScope-1.7.10-1.0.0.jar")

mode = sys.argv[1] if len(sys.argv) > 1 else "vanilla"
run_dir = os.path.join(DEV_TEST, "run-dedicated-server-" + mode)
results = os.path.join(DEV_TEST, "results")
log_path = os.path.join(results, "dedicated-server-" + mode + ".log")
os.makedirs(results, exist_ok=True)
if os.path.isdir(run_dir):
    shutil.rmtree(run_dir)
mods_dir = os.path.join(run_dir, "mods")
os.makedirs(mods_dir, exist_ok=True)

with open(os.path.join(run_dir, "eula.txt"), "w", encoding="utf-8") as f:
    f.write("eula=true\n")
with open(os.path.join(run_dir, "server.properties"), "w", encoding="utf-8") as f:
    f.write("online-mode=false\n")
    f.write("server-port=0\n")
    f.write("level-name=world\n")
    f.write("level-type=FLAT\n")
    f.write("allow-nether=false\n")
    f.write("spawn-protection=0\n")
    f.write("max-tick-time=-1\n")
    f.write("motd=BlockScope dedicated test\n")

shutil.copyfile(MOD_JAR, os.path.join(mods_dir, os.path.basename(MOD_JAR)))
if mode == "with_nevermine":
    if not os.path.isfile(NEVERMINE_SRC):
        sys.exit("Nevermine jar not found: " + NEVERMINE_SRC)
    shutil.copyfile(NEVERMINE_SRC, os.path.join(mods_dir, "Nevermine-2.5(Fix).jar"))

with open(os.path.join(VERSION_DIR, "1.7.10level.json"), encoding="utf-8") as f:
    data = json.load(f)

cp = [SERVER_JAR]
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

args = [
    JAVA,
    "-Xms512M", "-Xmx2G",
    "-Djava.net.useSystemProxies=false",
    "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=1",
    "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=1",
    "-cp", ";".join(cp),
    "net.minecraft.launchwrapper.Launch",
    "--gameDir", run_dir,
    "--tweakClass", "cpw.mods.fml.common.launcher.FMLServerTweaker",
    "--nogui",
]

print("mode:", mode, flush=True)
print("mods:", sorted(os.listdir(mods_dir)))
lines = []
done_seen = False
timed_out = False
logf = open(log_path, "w", encoding="utf-8", errors="replace")
proc = subprocess.Popen(args, cwd=run_dir, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                        stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace",
                        bufsize=1)

def reader():
    global done_seen
    for line in proc.stdout:
        logf.write(line)
        logf.flush()
        lines.append(line)
        print(line, end="", flush=True)
        if "Done (" in line and not done_seen:
            done_seen = True
            try:
                proc.stdin.write("stop\n")
                proc.stdin.flush()
            except Exception as e:
                print("failed to send stop:", e)

t = threading.Thread(target=reader, daemon=True)
t.start()
deadline = time.time() + 240
while time.time() < deadline:
    if done_seen and proc.poll() is not None:
        break
    if proc.poll() is not None and not done_seen:
        break
    if done_seen:
        time.sleep(0.5)
        if proc.poll() is None:
            try:
                proc.stdin.write("stop\n")
                proc.stdin.flush()
            except Exception:
                pass
            try:
                proc.wait(timeout=20)
            except Exception:
                pass
            break
    time.sleep(0.2)
if proc.poll() is None:
    timed_out = True
    proc.kill()
t.join(timeout=5)
logf.close()
text = "".join(lines)

cfg_dir = os.path.join(run_dir, "config", "BlockScope")
settings_path = os.path.join(cfg_dir, "settings.json")
profiles_dir = os.path.join(cfg_dir, "profiles")
profile_files = sorted(os.listdir(profiles_dir)) if os.path.isdir(profiles_dir) else []
default_profile = ""
if "default.json" in profile_files:
    try:
        default_profile = open(os.path.join(profiles_dir, "default.json"), encoding="utf-8").read()
    except Exception:
        default_profile = ""

client_traces = [ln for ln in text.splitlines()
                 if "com.blockscope.client" in ln or "net.minecraft.client" in ln]
hook_lines = [ln for ln in text.splitlines() if "Hooked " in ln and "BlockScope" in ln]

checks = {
    "server reached Done and stopped cleanly": done_seen and ("Stopping server" in text or "Stopping the server" in text),
    "BlockScope loaded on dedicated server (preInit log)": "[BlockScope] preInit: profile=" in text,
    "BlockScope registered as mod (blockscope in mod list)": "blockscope" in text.lower(),
    "no NoClassDefFoundError": "NoClassDefFoundError" not in text,
    "no ClassNotFoundException": "ClassNotFoundException" not in text,
    "no client GUI/render class referenced or loaded on server": len(client_traces) == 0,
    "no ASM hooks applied on dedicated server (client-only)": len(hook_lines) == 0 and "Hook failed" not in text,
    "no BlockScope errors in log": not any("[BlockScope]" in ln and ("ERROR" in ln or "Exception" in ln)
                                          for ln in text.splitlines()),
    "server-side default profile generated (profiles/default.json)": "default.json" in profile_files
        and '"name"' in default_profile and '"targets"' in default_profile and '"mode"' in default_profile,
    "server profile targets contain no runtime state (no enabled-xray flag in profile)": '"xrayEnabled"' not in default_profile,
    "server wrote no BlockScope files into the world folder": not any(
        "blockscope" in name.lower() for name in os.listdir(os.path.join(run_dir, "world"))),
}
if client_traces:
    print("client traces:", client_traces[:5])
if hook_lines:
    print("hook lines:", hook_lines[:5])
print("----- DEDICATED SERVER CHECKS -----")
all_ok = True
for k, v in checks.items():
    print(("PASS " if v else "FAIL ") + k)
    all_ok = all_ok and v
if timed_out:
    print("NOTE: server process killed after timeout")
    all_ok = False
print("DEDICATED SERVER RESULT:", "PASS" if all_ok else "FAIL")
sys.exit(0 if all_ok else 1)
