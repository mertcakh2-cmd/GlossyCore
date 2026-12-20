#!/usr/bin/env python3
"""Generates Glossy's LWJGL2-compatible OpenGL classes (Java) and their JNI bindings (C).
Java API surface: read from the public LWJGL 2.9 jar with javap.
C prototypes: read from the gl4es headers. Anything that cannot be mapped safely becomes a
stub that throws UnsupportedOperationException with the function name."""
import argparse
import os
import re
import subprocess
import sys

PKG = "org.lwjgl.opengl"
CLASSES = ["GL11", "GL12", "GL13", "GL14", "GL15", "GL20", "GL21", "GL30", "GL31", "GL32", "GL33",
           "ARBMultitexture", "ARBFramebufferObject", "EXTFramebufferObject", "EXTBlendFuncSeparate",
           "ARBVertexBufferObject", "ARBShaderObjects", "ARBVertexShader", "ARBFragmentShader"]

JPRIM = {"int": "I", "float": "F", "double": "D", "long": "J", "boolean": "Z", "byte": "B", "short": "S", "char": "C"}
ELEM = {"ByteBuffer": 1, "ShortBuffer": 2, "CharBuffer": 2, "IntBuffer": 4, "FloatBuffer": 4, "LongBuffer": 8, "DoubleBuffer": 8}
TCHAR = {"ByteBuffer": "b", "ShortBuffer": "s", "CharBuffer": "s", "IntBuffer": "i", "FloatBuffer": "f", "LongBuffer": "l", "DoubleBuffer": "d"}
JT = {"I": "int", "F": "float", "D": "double", "Z": "boolean", "B": "byte", "S": "short", "J": "long", "V": "void"}
JC = {"I": "jint", "F": "jfloat", "D": "jdouble", "Z": "jboolean", "B": "jbyte", "S": "jshort", "J": "jlong", "V": "void"}
CT = {"I": "int", "F": "float", "D": "double", "Z": "unsigned char", "B": "signed char", "S": "short", "J": "long", "P": "void *", "V": "void"}
OUT_KINDS = {"int": 4, "float": 4, "double": 8, "boolean": 1, "long": 8}
CTYPE_CAT = {
    "void": "V", "GLvoid": "V", "GLenum": "I", "GLint": "I", "GLuint": "I", "GLsizei": "I", "GLbitfield": "I",
    "GLfloat": "F", "GLclampf": "F", "GLdouble": "D", "GLclampd": "D", "GLboolean": "Z",
    "GLbyte": "B", "GLubyte": "B", "GLchar": "B", "GLcharARB": "B", "GLshort": "S", "GLushort": "S", "GLhalf": "S",
    "GLintptr": "J", "GLsizeiptr": "J", "GLint64": "J", "GLuint64": "J", "GLintptrARB": "J", "GLsizeiptrARB": "J",
    "GLhandleARB": "I", "GLfixed": "I",
}

FIELD_RE = re.compile(r"^\s+public static final (\w+) (\w+) = (.+);\s*$")
METH_RE = re.compile(r"^\s+public static (?:final )?([\w.\[\]]+) (\w+)\((.*?)\)(?: throws [\w.,\s]+)?;\s*$")
DESC_RE = re.compile(r"^\s+descriptor: (.+)$")


def run_javap(jar, cls):
    r = subprocess.run(["javap", "-public", "-s", "-constants", "-cp", jar, PKG + "." + cls],
                       capture_output=True, text=True)
    return r.stdout if r.returncode == 0 else None


def parse_class(text):
    consts, methods = [], []
    lines = text.splitlines()
    i = 0
    while i < len(lines):
        m = FIELD_RE.match(lines[i])
        if m:
            consts.append(m.groups())
            i += 1
            continue
        m = METH_RE.match(lines[i])
        if m and i + 1 < len(lines) and DESC_RE.match(lines[i + 1]):
            raw = m.group(3).strip()
            ptypes = [p.strip() for p in raw.split(",")] if raw else []
            methods.append((m.group(1), m.group(2), ptypes))
            i += 2
            continue
        i += 1
    return consts, methods


def cat_of_ctype(t):
    t = t.replace("const", " ")
    if "*" in t:
        return "P"
    t = " ".join(t.split())
    return CTYPE_CAT.get(t, "?")


def parse_cargs(s):
    s = " ".join(s.replace("\n", " ").split())
    if s in ("", "void"):
        return []
    out = []
    for a in s.split(","):
        toks = a.strip().replace("*", " * ").split()
        name = ""
        if len(toks) >= 2 and toks[-1] != "*" and toks[-1] not in CTYPE_CAT and not toks[-1].startswith("GL"):
            name = toks[-1]
            ctype = " ".join(toks[:-1])
        else:
            ctype = " ".join(toks)
        out.append((cat_of_ctype(ctype), name))
    return out


def load_protos(root):
    protos, files = {}, []
    for dp, _dn, fns in os.walk(root):
        for f in fns:
            if f in ("gl.h", "glext.h"):
                files.append(os.path.join(dp, f))
    rx = re.compile(r"GLAPI\s+([\w\s\*]+?)\s*(?:GLAPIENTRY|APIENTRY)\s+(gl\w+)\s*\(([^)]*)\)\s*;")
    for fp in sorted(files):
        txt = re.sub(r"/\*.*?\*/", " ", open(fp, errors="replace").read(), flags=re.S)
        for m in rx.finditer(txt):
            if m.group(2) not in protos:
                protos[m.group(2)] = (cat_of_ctype(m.group(1)), parse_cargs(m.group(3)))
    print("C prototypes: %d from %d header(s)" % (len(protos), len(files)))
    return protos


def make_jparams(types):
    out = []
    for i, t in enumerate(types):
        v = "a%d" % i
        if t in JPRIM:
            out.append({"cat": JPRIM[t], "var": v, "jt": t})
        elif t.startswith("java.nio.") and t[9:] in ELEM:
            out.append({"cat": "BUF", "var": v, "jt": t, "elem": ELEM[t[9:]], "tc": TCHAR[t[9:]]})
        else:
            out.append({"cat": "X", "var": v, "jt": t})
    return out


def candidates(name, jp, jret):
    b = next((p for p in jp if p["cat"] == "BUF"), None)
    if b:
        tcs = [b["tc"]]
    else:
        tcs = {"int": ["i"], "float": ["f"], "double": ["d"], "boolean": ["b"]}.get(jret, [])
    out = [name, name + "v"]
    for t in tcs:
        out += [name + t, name + t + "v"]
    for suf in ("ARB", "EXT"):
        if name.endswith(suf):
            out.append(name[:-len(suf)])
    seen, res = set(), []
    for c in out:
        if c not in seen:
            seen.add(c)
            res.append(c)
    return res


def compat(p, c):
    k = p["cat"]
    if k == "BUF":
        return c == "P"
    if k == "J":
        return c in ("J", "P")
    return k == c


def extra_for(fn, pname, ccat, buf, jret, tmp_out):
    p = pname.lower()
    if ccat in ("I", "J"):
        if p in ("count", "n", "num", "number") and ccat == "I":
            if buf is None:
                return ("extra", "1")
            v = buf["var"]
            expr = "(%s == null ? 0 : %s.remaining())" % (v, v)
            m = re.search(r"UniformMatrix([2-4])", fn)
            if m:
                return ("extra", "(%s / %d)" % (expr, int(m.group(1)) ** 2))
            m = re.search(r"Uniform([1-4])", fn)
            if m:
                return ("extra", "(%s / %s)" % (expr, m.group(1)))
            return ("extra", expr)
        if p in ("size", "length") and buf is not None:
            v = buf["var"]
            return ("extra", "(%s == null ? 0 : %s.remaining() * %d)" % (v, v, buf["elem"]))
        if p == "type" and fn == "glCallLists" and buf is not None:
            return ("extra", {1: "0x1401", 2: "0x1403", 4: "0x1405"}.get(buf["elem"], "0x1405"))
        return None
    if ccat == "P":
        if not tmp_out and jret in OUT_KINDS:
            return ("tmp_out",)
        if fn == "glBufferData" and p == "data":
            return ("null",)
    return None


def try_plan(cname, proto, jp, jret):
    cret, cargs = proto
    if cret in ("?", "P"):
        return None
    if any(c in ("?", "V") for c, _ in cargs):
        return None
    pre = []
    if (cname.startswith("glDelete") and jret == "void" and len(jp) == 1 and jp[0]["cat"] == "I"
            and [c for c, _ in cargs] == ["I", "P"]):
        return ([("extra", "1", "I"), ("tmp_in", "P")], ["TMP.putInt(0, %s);" % jp[0]["var"]], ("void",), cret)
    buf = next((p for p in jp if p["cat"] == "BUF"), None)
    plan, j, tmp_out = [], 0, False
    for ccat, pname in cargs:
        if j < len(jp) and compat(jp[j], ccat):
            plan.append(("java", j, ccat))
            j += 1
            continue
        e = extra_for(cname, pname, ccat, buf, jret, tmp_out)
        if e is None:
            return None
        if e[0] == "tmp_out":
            tmp_out = True
        plan.append(e + (ccat,))
    if j != len(jp):
        return None
    if tmp_out:
        if cret != "V" or jret not in OUT_KINDS:
            return None
        ret_mode = ("tmp", jret)
    elif jret == "void":
        ret_mode = ("void",)
    else:
        if {"int": "I", "float": "F", "double": "D", "boolean": "Z", "long": "J"}.get(jret) != cret:
            return None
        ret_mode = ("direct", jret)
    return (plan, pre, ret_mode, cret)


def emit_native(nid, name, cname, cret, cargs, plan, jp, jret, ret_mode, pre):
    kinds, exprs = [], []
    for it, (ccat, _n) in zip(plan, cargs):
        k = it[0]
        if k == "java":
            p = jp[it[1]]
            if p["cat"] == "BUF":
                v = p["var"]
                kinds.append("BUF")
                exprs.append("%s, (%s == null ? 0 : %s.position() * %d)" % (v, v, v, p["elem"]))
            elif p["cat"] == "J" and ccat == "P":
                kinds.append("J")
                exprs.append(p["var"])
            else:
                kinds.append(p["cat"])
                exprs.append(p["var"])
        elif k == "extra":
            if ccat == "J":
                kinds.append("J")
                exprs.append("(long) (%s)" % it[1])
            else:
                kinds.append("I")
                exprs.append("(int) (%s)" % it[1])
        elif k in ("tmp_out", "tmp_in"):
            kinds.append("BUF")
            exprs.append("TMP, 0")
        else:
            kinds.append("J")
            exprs.append("0L")
    jparams, desc = [], ""
    for i, k in enumerate(kinds):
        if k == "BUF":
            jparams.append("java.nio.Buffer p%d, int p%do" % (i, i))
            desc += "Ljava/nio/Buffer;I"
        else:
            jparams.append("%s p%d" % (JT[k], i))
            desc += k
    ndecl = "    private static native %s n%d(%s);" % (JT[cret], nid, ", ".join(jparams))
    jdesc = "(%s)%s" % (desc, cret)

    sig = ", ".join("%s %s" % (p["jt"], p["var"]) for p in jp)
    call = "n%d(%s)" % (nid, ", ".join(exprs))
    jl = ["    public static %s %s(%s) {" % (jret, name, sig)]
    jl += ["        " + s for s in pre]
    mode = ret_mode[0]
    if mode == "void":
        jl.append("        %s;" % call)
    elif mode == "direct":
        jl.append("        return %s;" % call)
    else:
        jl.append("        %s;" % call)
        rd = {"int": "TMP.getInt(0)", "float": "TMP.getFloat(0)", "double": "TMP.getDouble(0)",
              "boolean": "TMP.get(0) != 0", "long": "TMP.getLong(0)"}[ret_mode[1]]
        jl.append("        return %s;" % rd)
    jl.append("    }")
    jl.append(ndecl)

    cp = []
    for i, k in enumerate(kinds):
        cp.append("jobject p%d, jint p%do" % (i, i) if k == "BUF" else "%s p%d" % (JC[k], i))
    ctypes = ", ".join(CT[c] for c, _ in cargs) or "void"
    cargsx = []
    for i, ((ccat, _n), k) in enumerate(zip(cargs, kinds)):
        if ccat == "P":
            cargsx.append("bp(e, p%d, p%do)" % (i, i) if k == "BUF" else "(void *)(intptr_t) p%d" % i)
        else:
            cargsx.append("(%s) p%d" % (CT[ccat], i))
    ret_c = JC[cret]
    cl = ["static %s N_%d(JNIEnv *e, jclass c%s) {" % (ret_c, nid, "".join(", " + x for x in cp)),
          "    static void *fp;",
          "    if (!fp) fp = glossy_gl_sym(\"%s\");" % cname,
          "    if (!fp) { glossy_unsupported(e, \"%s\"); return%s; }" % (cname, "" if cret == "V" else " 0")]
    callc = "((%s (*)(%s)) fp)(%s)" % (CT[cret], ctypes, ", ".join(cargsx))
    if cret == "V":
        cl.append("    %s;" % callc)
    else:
        cl.append("    return (%s) %s;" % (ret_c, callc))
    cl.append("}")
    return jl, cl, ("n%d" % nid, jdesc, "N_%d" % nid)


def emit_stub(cls, name, jret, ptypes):
    sig = ", ".join("%s a%d" % (t, i) for i, t in enumerate(ptypes))
    return '    public static %s %s(%s) { throw new UnsupportedOperationException("%s.%s(%s) is not implemented by Glossy"); }' % (
        jret, name, sig, cls, name, ", ".join(ptypes))


EXTRA = {}
GL11_PRELUDE = ["    private static native String nGetString(int name);"]
GL20_PRELUDE = [
    "    private static native void nShaderSource(int shader, java.nio.ByteBuffer src, int len);",
    "    private static native int nGetUniformLocation(int program, java.nio.ByteBuffer name);",
    "    private static native int nGetAttribLocation(int program, java.nio.ByteBuffer name);",
    "    private static native void nBindAttribLocation(int program, int index, java.nio.ByteBuffer name);",
    "    private static native int nGetInfoLog(boolean program, int obj, java.nio.ByteBuffer out, int max);",
    "    private static java.nio.ByteBuffer cstr(CharSequence s) {",
    "        byte[] b = s.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);",
    "        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocateDirect(b.length + 1).order(java.nio.ByteOrder.nativeOrder());",
    "        bb.put(b);",
    "        bb.put((byte) 0);",
    "        bb.rewind();",
    "        return bb;",
    "    }",
    "    private static String infoLog(boolean program, int obj, int max) {",
    "        if (max <= 0) return \"\";",
    "        java.nio.ByteBuffer out = java.nio.ByteBuffer.allocateDirect(max).order(java.nio.ByteOrder.nativeOrder());",
    "        int n = nGetInfoLog(program, obj, out, max);",
    "        byte[] b = new byte[Math.max(0, Math.min(n, max))];",
    "        out.rewind();",
    "        out.get(b);",
    "        return new String(b, java.nio.charset.StandardCharsets.UTF_8);",
    "    }",
]


def extra(cls, name, types, text):
    EXTRA[(cls, name, tuple(types))] = text


extra("GL11", "glGetString", ["int"], "    public static String glGetString(int name) { return nGetString(name); }")
extra("GL20", "glShaderSource", ["int", "java.lang.CharSequence"],
      "    public static void glShaderSource(int shader, CharSequence string) {\n"
      "        byte[] b = string.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);\n"
      "        nShaderSource(shader, cstr(string), b.length);\n    }")
extra("GL20", "glGetUniformLocation", ["int", "java.lang.CharSequence"],
      "    public static int glGetUniformLocation(int program, CharSequence name) { return nGetUniformLocation(program, cstr(name)); }")
extra("GL20", "glGetAttribLocation", ["int", "java.lang.CharSequence"],
      "    public static int glGetAttribLocation(int program, CharSequence name) { return nGetAttribLocation(program, cstr(name)); }")
extra("GL20", "glBindAttribLocation", ["int", "int", "java.lang.CharSequence"],
      "    public static void glBindAttribLocation(int program, int index, CharSequence name) { nBindAttribLocation(program, index, cstr(name)); }")
extra("GL20", "glGetShaderInfoLog", ["int", "int"],
      "    public static String glGetShaderInfoLog(int shader, int maxLength) { return infoLog(false, shader, maxLength); }")
extra("GL20", "glGetProgramInfoLog", ["int", "int"],
      "    public static String glGetProgramInfoLog(int program, int maxLength) { return infoLog(true, program, maxLength); }")

C_HEAD = """/* GENERATED by tools/gen_lwjgl.py - do not edit */
#include <jni.h>
#include <stdint.h>
#include <string.h>
#include "glossy.h"

static void glossy_unsupported(JNIEnv *e, const char *name) {
    jclass k = (*e)->FindClass(e, "java/lang/UnsupportedOperationException");
    if (k) (*e)->ThrowNew(e, k, name);
}

static void *bp(JNIEnv *e, jobject b, jint off) {
    char *p;
    if (!b) return NULL;
    p = (char *) (*e)->GetDirectBufferAddress(e, b);
    return p ? (void *) (p + off) : NULL;
}
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--jar", required=True)
    ap.add_argument("--headers", required=True)
    ap.add_argument("--out-java", required=True)
    ap.add_argument("--out-c", required=True)
    ap.add_argument("--report", required=True)
    a = ap.parse_args()

    protos = load_protos(a.headers)
    if not protos:
        print("WARNING: no C prototypes found - nothing can be bound")
    outdir = os.path.join(a.out_java, "org", "lwjgl", "opengl")
    os.makedirs(outdir, exist_ok=True)

    c_funcs, tables, report = [], [], []
    nid = 0
    for cls in CLASSES:
        text = run_javap(a.jar, cls)
        if not text:
            report.append("%s: not in jar, skipped" % cls)
            continue
        consts, methods = parse_class(text)
        body, reg, stubs = [], [], []
        auto = ext = 0
        for jret, name, ptypes in methods:
            key = (cls, name, tuple(ptypes))
            if key in EXTRA:
                body.append(EXTRA[key])
                ext += 1
                continue
            jp = make_jparams(ptypes)
            done = False
            if all(p["cat"] != "X" for p in jp):
                for cname in candidates(name, jp, jret):
                    if cname not in protos:
                        continue
                    r = try_plan(cname, protos[cname], jp, jret)
                    if r is None:
                        continue
                    plan, pre, ret_mode, cret = r
                    nid += 1
                    jl, cl, entry = emit_native(nid, name, cname, cret, protos[cname][1], plan, jp, jret, ret_mode, pre)
                    body.extend(jl)
                    c_funcs.extend(cl)
                    reg.append(entry)
                    auto += 1
                    done = True
                    break
            if not done:
                body.append(emit_stub(cls, name, jret, ptypes))
                stubs.append("%s(%s)" % (name, ", ".join(t.split(".")[-1] for t in ptypes)))
        report.append("%s: %d methods, %d bound, %d hand-written, %d stubs" % (cls, len(methods), auto, ext, len(stubs)))
        for s in stubs:
            report.append("    stub  %s.%s" % (cls, s))

        java = ["package org.lwjgl.opengl;", "", "/* GENERATED by tools/gen_lwjgl.py - do not edit */",
                "public final class %s {" % cls, "    private %s() { }" % cls,
                "    private static final java.nio.ByteBuffer TMP = java.nio.ByteBuffer.allocateDirect(64).order(java.nio.ByteOrder.nativeOrder());"]
        for t, n, v in consts:
            if t in ("int", "long", "float", "double", "short", "byte", "boolean"):
                java.append("    public static final %s %s = %s;" % (t, n, v))
        if cls == "GL11":
            java += GL11_PRELUDE
        if cls == "GL20":
            java += GL20_PRELUDE
        java += body
        java.append("}")
        with open(os.path.join(outdir, cls + ".java"), "w") as f:
            f.write("\n".join(java) + "\n")
        if reg:
            tables.append((cls, reg))

    # ContextCapabilities with the same public flags as the real class
    text = run_javap(a.jar, "ContextCapabilities")
    if not text:
        sys.exit("ContextCapabilities not found in the jar")
    flags = re.findall(r"^\s+public (?:final )?boolean (\w+);", text, re.M)
    cc = ["package org.lwjgl.opengl;", "", "/* GENERATED by tools/gen_lwjgl.py - do not edit */",
          "public final class ContextCapabilities {"]
    cc += ["    public boolean %s;" % f for f in flags]
    cc += [
        "    ContextCapabilities() { }",
        "    void populate(String version, String ext) {",
        "        int num = 11;",
        "        try { String[] v = version.trim().split(\"[ .]\"); num = Integer.parseInt(v[0]) * 10 + Integer.parseInt(v[1]); } catch (Throwable ignored) { }",
        "        for (java.lang.reflect.Field f : ContextCapabilities.class.getFields()) {",
        "            if (f.getType() != boolean.class || !f.getName().startsWith(\"OpenGL\")) continue;",
        "            try { f.setBoolean(this, Integer.parseInt(f.getName().substring(6)) <= num); } catch (Throwable ignored) { }",
        "        }",
        "        if (ext != null) for (String e : ext.split(\"\\\\s+\")) {",
        "            try { ContextCapabilities.class.getField(e).setBoolean(this, true); } catch (Throwable ignored) { }",
        "        }",
        "    }",
        "}",
    ]
    with open(os.path.join(outdir, "ContextCapabilities.java"), "w") as f:
        f.write("\n".join(cc) + "\n")
    report.append("ContextCapabilities: %d flags" % len(flags))

    c = [C_HEAD] + c_funcs + [""]
    for cls, reg in tables:
        c.append("static const JNINativeMethod T_%s[] = {" % cls)
        c += ['    {"%s", "%s", (void *) %s},' % e for e in reg]
        c.append("};")
    c += ["", "int glossy_register_gl(JNIEnv *env) {", "    int total = 0;", "    jclass k;"]
    for cls, reg in tables:
        n = len(reg)
        c.append('    k = (*env)->FindClass(env, "org/lwjgl/opengl/%s");' % cls)
        c.append("    if (k) { if ((*env)->RegisterNatives(env, k, T_%s, %d) == 0) total += %d; else (*env)->ExceptionClear(env); }" % (cls, n, n))
        c.append("    else (*env)->ExceptionClear(env);")
    c += ["    return total;", "}", ""]
    with open(a.out_c, "w") as f:
        f.write("\n".join(c))
    with open(a.report, "w") as f:
        f.write("\n".join(report) + "\n")
    print("\n".join(l for l in report if not l.startswith("    stub")))
    print("generated %d native bindings" % nid)


main()
