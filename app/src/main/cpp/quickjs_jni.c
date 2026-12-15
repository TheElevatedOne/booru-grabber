// Minimal JNI bridge to quickjs-ng for the site sources.
//
// One runtime + context per QuickJs object. Kotlin calls global functions with string arguments and gets a
// string back; JS calls back into Kotlin through the global __host(name, a, b) function. Strings cross the
// boundary as UTF-16 (JNI) <-> UTF-8 (QuickJS), converted here so characters outside the BMP survive.
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "quickjs.h"

typedef struct {
    JSRuntime *rt;
    JSContext *ctx;
    JNIEnv *env;     // env of the current call (all calls come from one thread)
    jobject host;    // global ref to the Host callback
    jmethodID hostCall;
    int64_t deadline;  // ms, 0 = none
} Engine;

static int64_t now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static int interrupt_handler(JSRuntime *rt, void *opaque) {
    Engine *e = (Engine *)opaque;
    return e->deadline > 0 && now_ms() > e->deadline;
}

// ---- string conversion ------------------------------------------------------------------

static jstring utf8_to_jstring(JNIEnv *env, const char *s, size_t len) {
    jchar *buf = (jchar *)malloc((len + 1) * sizeof(jchar));
    if (!buf) return NULL;
    size_t o = 0;
    const unsigned char *p = (const unsigned char *)s, *end = p + len;
    while (p < end) {
        uint32_t c = *p++;
        if (c >= 0x80) {
            int extra = c >= 0xF0 ? 3 : c >= 0xE0 ? 2 : c >= 0xC0 ? 1 : 0;
            c &= extra == 3 ? 0x07 : extra == 2 ? 0x0F : 0x1F;
            if (extra == 0) c = 0xFFFD;
            for (int i = 0; i < extra && p < end; i++) c = (c << 6) | (*p++ & 0x3F);
        }
        if (c >= 0x10000) {
            c -= 0x10000;
            buf[o++] = (jchar)(0xD800 + (c >> 10));
            buf[o++] = (jchar)(0xDC00 + (c & 0x3FF));
        } else {
            buf[o++] = (jchar)c;
        }
    }
    jstring r = (*env)->NewString(env, buf, (jsize)o);
    free(buf);
    return r;
}

// Returns a malloc'ed UTF-8 copy of a Java string; *outLen receives its byte length
static char *jstring_to_utf8(JNIEnv *env, jstring js, size_t *outLen) {
    if (!js) {
        *outLen = 0;
        char *e = malloc(1);
        e[0] = 0;
        return e;
    }
    jsize n = (*env)->GetStringLength(env, js);
    const jchar *chars = (*env)->GetStringChars(env, js, NULL);
    char *buf = (char *)malloc((size_t)n * 3 + 1);
    size_t o = 0;
    for (jsize i = 0; i < n; i++) {
        uint32_t c = chars[i];
        if (c >= 0xD800 && c <= 0xDBFF && i + 1 < n && chars[i + 1] >= 0xDC00 && chars[i + 1] <= 0xDFFF) {
            c = 0x10000 + ((c - 0xD800) << 10) + (chars[i + 1] - 0xDC00);
            i++;
        }
        if (c < 0x80) buf[o++] = (char)c;
        else if (c < 0x800) {
            buf[o++] = (char)(0xC0 | (c >> 6));
            buf[o++] = (char)(0x80 | (c & 0x3F));
        } else if (c < 0x10000) {
            buf[o++] = (char)(0xE0 | (c >> 12));
            buf[o++] = (char)(0x80 | ((c >> 6) & 0x3F));
            buf[o++] = (char)(0x80 | (c & 0x3F));
        } else {
            buf = realloc(buf, (size_t)n * 3 + 4 + o);
            buf[o++] = (char)(0xF0 | (c >> 18));
            buf[o++] = (char)(0x80 | ((c >> 12) & 0x3F));
            buf[o++] = (char)(0x80 | ((c >> 6) & 0x3F));
            buf[o++] = (char)(0x80 | (c & 0x3F));
        }
    }
    (*env)->ReleaseStringChars(env, js, chars);
    buf[o] = 0;
    *outLen = o;
    return buf;
}

static JSValue new_js_string(JSContext *ctx, JNIEnv *env, jstring s) {
    size_t len;
    char *u = jstring_to_utf8(env, s, &len);
    JSValue v = JS_NewStringLen(ctx, u, len);
    free(u);
    return v;
}

static jstring js_to_jstring(JNIEnv *env, JSContext *ctx, JSValueConst v) {
    size_t len = 0;
    const char *s = JS_ToCStringLen(ctx, &len, v);
    if (!s) {
        JS_FreeValue(ctx, JS_GetException(ctx));
        return (*env)->NewStringUTF(env, "");
    }
    jstring r = utf8_to_jstring(env, s, len);
    JS_FreeCString(ctx, s);
    return r;
}

// "\u0001" + message + stack: the Kotlin side recognises errors by the leading control character
static jstring exception_string(JNIEnv *env, JSContext *ctx) {
    JSValue exc = JS_GetException(ctx);
    const char *msg = JS_ToCString(ctx, exc);
    char *full = NULL;
    const char *stack = NULL;
    JSValue st = JS_UNDEFINED;
    if (JS_IsObject(exc)) {
        st = JS_GetPropertyStr(ctx, exc, "stack");
        if (JS_IsString(st)) stack = JS_ToCString(ctx, st);
    }
    size_t n = (msg ? strlen(msg) : 7) + (stack ? strlen(stack) : 0) + 4;
    full = malloc(n);
    snprintf(full, n, "\x01%s%s%s", msg ? msg : "unknown", stack ? "\n" : "", stack ? stack : "");
    if (msg) JS_FreeCString(ctx, msg);
    if (stack) JS_FreeCString(ctx, stack);
    JS_FreeValue(ctx, st);
    JS_FreeValue(ctx, exc);
    jstring r = utf8_to_jstring(env, full, strlen(full));
    free(full);
    return r;
}

// ---- __host(name, a, b) -------------------------------------------------------------------

static JSValue js_host(JSContext *ctx, JSValueConst this_val, int argc, JSValueConst *argv) {
    Engine *e = (Engine *)JS_GetContextOpaque(ctx);
    JNIEnv *env = e->env;
    jstring args[3] = {NULL, NULL, NULL};
    for (int i = 0; i < 3 && i < argc; i++) {
        if (JS_IsUndefined(argv[i]) || JS_IsNull(argv[i])) continue;
        size_t len = 0;
        const char *s = JS_ToCStringLen(ctx, &len, argv[i]);
        if (!s) return JS_EXCEPTION;
        args[i] = utf8_to_jstring(env, s, len);
        JS_FreeCString(ctx, s);
    }
    jstring r = (jstring)(*env)->CallObjectMethod(env, e->host, e->hostCall, args[0], args[1], args[2]);
    for (int i = 0; i < 3; i++)
        if (args[i]) (*env)->DeleteLocalRef(env, args[i]);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return JS_ThrowInternalError(ctx, "host call failed");
    }
    if (!r) return JS_UNDEFINED;
    JSValue v = new_js_string(ctx, env, r);
    (*env)->DeleteLocalRef(env, r);
    return v;
}

// ---- JNI ------------------------------------------------------------------------------------

#define FN(name) Java_io_github_theelevatedone_boorugrabber_js_QuickJs_##name

JNIEXPORT jlong JNICALL FN(nativeCreate)(JNIEnv *env, jobject thiz, jobject host) {
    Engine *e = calloc(1, sizeof(Engine));
    e->rt = JS_NewRuntime();
    JS_SetMaxStackSize(e->rt, 6 * 1024 * 1024);
    JS_SetMemoryLimit(e->rt, 512 * 1024 * 1024);
    JS_SetInterruptHandler(e->rt, interrupt_handler, e);
    e->ctx = JS_NewContext(e->rt);
    JS_SetContextOpaque(e->ctx, e);
    e->host = (*env)->NewGlobalRef(env, host);
    jclass cls = (*env)->GetObjectClass(env, host);
    e->hostCall = (*env)->GetMethodID(env, cls, "call", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
    JSValue global = JS_GetGlobalObject(e->ctx);
    JS_SetPropertyStr(e->ctx, global, "__host", JS_NewCFunction(e->ctx, js_host, "__host", 3));
    JS_FreeValue(e->ctx, global);
    return (jlong)(intptr_t)e;
}

JNIEXPORT void JNICALL FN(nativeDestroy)(JNIEnv *env, jobject thiz, jlong ptr) {
    Engine *e = (Engine *)(intptr_t)ptr;
    if (!e) return;
    JS_FreeContext(e->ctx);
    JS_FreeRuntime(e->rt);
    (*env)->DeleteGlobalRef(env, e->host);
    free(e);
}

JNIEXPORT jstring JNICALL FN(nativeEval)(JNIEnv *env, jobject thiz, jlong ptr, jstring code, jstring file, jint timeoutMs) {
    Engine *e = (Engine *)(intptr_t)ptr;
    e->env = env;
    JS_UpdateStackTop(e->rt);
    e->deadline = timeoutMs > 0 ? now_ms() + timeoutMs : 0;
    size_t len;
    char *src = jstring_to_utf8(env, code, &len);
    size_t flen;
    char *fname = jstring_to_utf8(env, file, &flen);
    JSValue r = JS_Eval(e->ctx, src, len, fname, JS_EVAL_TYPE_GLOBAL);
    free(src);
    free(fname);
    e->deadline = 0;
    jstring out;
    if (JS_IsException(r)) out = exception_string(env, e->ctx);
    else if (JS_IsUndefined(r) || JS_IsNull(r)) out = NULL;
    else out = js_to_jstring(env, e->ctx, r);
    JS_FreeValue(e->ctx, r);
    return out;
}

// Calls the global function `name` with string arguments (null -> undefined); the result is converted to a string
JNIEXPORT jstring JNICALL FN(nativeCall)(JNIEnv *env, jobject thiz, jlong ptr, jstring name, jobjectArray args, jint timeoutMs) {
    Engine *e = (Engine *)(intptr_t)ptr;
    e->env = env;
    JS_UpdateStackTop(e->rt);
    JSContext *ctx = e->ctx;
    size_t nlen;
    char *fname = jstring_to_utf8(env, name, &nlen);
    JSValue global = JS_GetGlobalObject(ctx);
    JSValue fn = JS_GetPropertyStr(ctx, global, fname);
    free(fname);
    if (!JS_IsFunction(ctx, fn)) {
        JS_FreeValue(ctx, fn);
        JS_FreeValue(ctx, global);
        return (*env)->NewStringUTF(env, "\x01no such function");
    }
    jsize argc = args ? (*env)->GetArrayLength(env, args) : 0;
    JSValue *argv = calloc((size_t)argc + 1, sizeof(JSValue));
    for (jsize i = 0; i < argc; i++) {
        jstring a = (jstring)(*env)->GetObjectArrayElement(env, args, i);
        argv[i] = a ? new_js_string(ctx, env, a) : JS_UNDEFINED;
        if (a) (*env)->DeleteLocalRef(env, a);
    }
    e->deadline = timeoutMs > 0 ? now_ms() + timeoutMs : 0;
    JSValue r = JS_Call(ctx, fn, global, argc, argv);
    e->deadline = 0;
    for (jsize i = 0; i < argc; i++) JS_FreeValue(ctx, argv[i]);
    free(argv);
    JS_FreeValue(ctx, fn);
    JS_FreeValue(ctx, global);
    jstring out;
    if (JS_IsException(r)) out = exception_string(env, ctx);
    else if (JS_IsUndefined(r) || JS_IsNull(r)) out = NULL;
    else out = js_to_jstring(env, ctx, r);
    JS_FreeValue(ctx, r);
    return out;
}

JNIEXPORT void JNICALL FN(nativeGc)(JNIEnv *env, jobject thiz, jlong ptr) {
    Engine *e = (Engine *)(intptr_t)ptr;
    JS_RunGC(e->rt);
}
