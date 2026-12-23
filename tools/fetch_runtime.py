#!/usr/bin/env python3
"""Builds runtime.zip (OpenJDK for Android from Termux's public repo) and copies every non-system
shared library the JDK needs into the app's native library folder, where Android resolves them by name."""
import gzip, lzma, os, re, shutil, subprocess, sys, tempfile, urllib.request, zipfile

MIRRORS = [
    "https://packages.termux.dev/apt/termux-main/",
    "https://packages-cf.termux.dev/apt/termux-main/",
    "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main/",
]
SKIP = {"termux-exec", "termux-tools", "termux-keyring", "termux-licenses", "termux-core", "bash", "coreutils",
        "dash", "apt", "dpkg", "busybox", "less", "util-linux", "command-not-found", "ca-certificates",
        "ca-certificates-java", "gawk", "grep", "sed", "findutils", "procps", "tar", "gzip", "bzip2", "xz-utils"}
SYSTEM = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libz.so", "libandroid.so", "libstdc++.so",
          "libEGL.so", "libGLESv1_CM.so", "libGLESv2.so", "libGLESv3.so", "libOpenSLES.so", "libvulkan.so",
          "libjnigraphics.so", "libmediandk.so", "libnativewindow.so", "libaaudio.so", "libcamera2ndk.so"}
CRITICAL = ["libjvm.so", "libjli.so", "libjava.so", "libnio.so", "libnet.so", "libzip.so", "libverify.so",
            "libjimage.so", "libextnet.so", "libmanagement.so"]


def fetch(rel):
    last = None
    for m in MIRRORS:
        try:
            req = urllib.request.Request(m + rel, headers={"User-Agent": "glossy-core-ci"})
            with urllib.request.urlopen(req, timeout=180) as r:
                return r.read()
        except Exception as e:
            last = e
            print(f"  mirror failed: {m}{rel}: {e}")
    raise RuntimeError(f"cannot fetch {rel}: {last}")


def load_index():
    base = "dists/stable/main/binary-aarch64/Packages"
    for suffix, dec in ((".xz", lzma.decompress), (".gz", gzip.decompress), ("", lambda b: b)):
        try:
            return dec(fetch(base + suffix)).decode("utf-8", "replace")
        except Exception as e:
            print("index variant failed:", suffix, e)
    sys.exit("cannot load the Termux package index")


def parse(text):
    pk = {}
    for para in text.split("\n\n"):
        d, key = {}, None
        for line in para.splitlines():
            if line.startswith((" ", "\t")):
                if key:
                    d[key] += "\n" + line
            elif ":" in line:
                key, v = line.split(":", 1)
                d[key] = v.strip()
        if "Package" in d:
            pk[d["Package"]] = d
    return pk


def resolve(pk, roots):
    need, seen, q = [], set(), list(roots)
    while q:
        n = q.pop(0)
        if n in seen or n in SKIP:
            continue
        seen.add(n)
        if n not in pk:
            print("  (not in index, skipped):", n)
            continue
        need.append(n)
        for grp in pk[n].get("Depends", "").split(","):
            grp = grp.strip()
            if grp:
                q.append(re.sub(r"\(.*?\)", "", grp.split("|")[0]).strip())
    return need


def needed(path):
    out = subprocess.run(["readelf", "-d", path], capture_output=True, text=True).stdout
    return re.findall(r"\(NEEDED\)\s+Shared library: \[([^\]]+)\]", out)


def main():
    out_zip = sys.argv[1]
    jni_out = sys.argv[2] if len(sys.argv) > 2 else None
    pk = parse(load_index())
    jdkpkg = os.environ.get("JDK_PKG", "openjdk-17")
    if jdkpkg not in pk:
        print("available:", sorted(n for n in pk if n.startswith("openjdk")))
        sys.exit(f"{jdkpkg} is not in the Termux index")
    need = resolve(pk, [jdkpkg])
    print("packages:", need)

    work = tempfile.mkdtemp(prefix="glossy-rt-")
    stage = os.path.join(work, "stage")
    os.makedirs(os.path.join(stage, "usr"))
    for name in need:
        d = pk[name]
        print("download", name, d["Filename"])
        deb = os.path.join(work, name + ".deb")
        with open(deb, "wb") as f:
            f.write(fetch(d["Filename"]))
        ex = os.path.join(work, "x-" + name)
        subprocess.run(["dpkg-deb", "-x", deb, ex], check=True)
        src = os.path.join(ex, "data/data/com.termux/files/usr")
        if os.path.isdir(src):
            subprocess.run(["cp", "-a", src + "/.", os.path.join(stage, "usr")], check=True)
        os.remove(deb)
        shutil.rmtree(ex)

    for rel in ("usr/share/doc", "usr/share/man", "usr/share/locale", "usr/include", "usr/man"):
        shutil.rmtree(os.path.join(stage, rel), ignore_errors=True)

    jvmdir = os.path.join(stage, "usr/lib/jvm")
    jdks = sorted(x for x in os.listdir(jvmdir) if x.startswith("java-")) if os.path.isdir(jvmdir) else []
    if not jdks:
        sys.exit("no JDK found in usr/lib/jvm; usr/lib has: " + str(sorted(os.listdir(os.path.join(stage, "usr/lib")))[:60]))
    jdk = os.path.join(jvmdir, jdks[0])
    for rel in ("jmods", "include", "man", "demo", "sample"):
        shutil.rmtree(os.path.join(jdk, rel), ignore_errors=True)
    print("JDK dir:", os.path.relpath(jdk, stage))

    index = {}
    for d in (os.path.join(jdk, "lib/server"), os.path.join(jdk, "lib"), os.path.join(stage, "usr/lib")):
        if os.path.isdir(d):
            for n in sorted(os.listdir(d)):
                p = os.path.join(d, n)
                if os.path.isfile(p) and n not in index:
                    index[n] = os.path.relpath(p, stage)

    missing, done, order = {}, set(), []

    def visit(name, by, out):
        if name in SYSTEM or name in done:
            return
        p = index.get(name)
        if not p:
            missing.setdefault(name, by)
            return
        done.add(name)
        for n in needed(os.path.join(stage, p)):
            visit(n, name, out)
        out.append(p)

    if "libjvm.so" not in index:
        sys.exit("libjvm.so not found in the runtime")
    visit("libjvm.so", "root", order)
    scratch = []
    for r in CRITICAL[1:]:
        if r in index:
            visit(r, "root", scratch)
        else:
            print("WARN: critical library not found:", r)
    java_bin = os.path.join(jdk, "bin/java")
    for n in needed(java_bin):
        visit(n, "bin/java", scratch)

    if missing:
        print("MISSING libraries (name <- needed by):")
        for k, v in missing.items():
            print("  ", k, "<-", v)
        sys.exit(3)

    # ---- every non-system library any JDK file needs, shipped as the app's own native libraries ----
    soft, ship, todo = {}, set(), []

    def consider(libname, by):
        if libname in SYSTEM:
            return
        p = index.get(libname)
        if p is None:
            soft.setdefault(libname, by)
            return
        if p.startswith("usr/lib/") and "/jvm/" not in p and p not in ship:
            ship.add(p)
            todo.append(p)

    elfs = []
    bindir = os.path.join(jdk, "bin")
    if os.path.isdir(bindir):
        elfs += [os.path.join(bindir, n) for n in sorted(os.listdir(bindir))]
    for d in (os.path.join(jdk, "lib"), os.path.join(jdk, "lib/server")):
        if os.path.isdir(d):
            elfs += [os.path.join(d, n) for n in sorted(os.listdir(d)) if n.endswith(".so")]
    for f in elfs:
        if os.path.isfile(f):
            for n in needed(f):
                consider(n, os.path.relpath(f, stage))
    while todo:
        p = todo.pop()
        for n in needed(os.path.join(stage, p)):
            consider(n, p)
    if soft:
        print("WARN: libraries needed but not found (features that use them will fail):")
        for k, v in sorted(soft.items()):
            print("  ", k, "<-", v)

    if jni_out:
        os.makedirs(jni_out, exist_ok=True)
        for p in sorted(ship):
            shutil.copy2(os.path.join(stage, p), os.path.join(jni_out, os.path.basename(p)))
        print("shipped as native libs:", sorted(os.path.basename(p) for p in ship))

    with open(os.path.join(stage, "load_order.txt"), "w") as f:
        f.write("" if jni_out else "\n".join(order) + "\n")

    os.makedirs(os.path.dirname(os.path.abspath(out_zip)), exist_ok=True)
    count = 0
    with zipfile.ZipFile(out_zip, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for root, dirs, files in os.walk(stage):
            for fn in files:
                p = os.path.join(root, fn)
                if os.path.isfile(p):
                    z.write(p, os.path.relpath(p, stage))
                    count += 1
    print(f"runtime.zip: {count} files, {os.path.getsize(out_zip) / 1048576:.1f} MB")


main()
