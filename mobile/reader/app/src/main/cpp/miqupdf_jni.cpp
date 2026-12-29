#include <android/bitmap.h>
#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <miqupdf/miqupdf.hpp>

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace {

std::string jstring_to_utf8(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

jstring utf8_to_jstring(JNIEnv* env, const std::string& s) {
    return env->NewStringUTF(s.c_str());
}

miqu::pdf::PdfDocument* from_handle(jlong handle) {
    return reinterpret_cast<miqu::pdf::PdfDocument*>(handle);
}

jobject make_rectf(JNIEnv* env, jclass rect_cls, jmethodID rect_ctor, const miqu::pdf::PdfRect& r) {
    return env->NewObject(rect_cls, rect_ctor, r.left, r.top, r.right, r.bottom);
}

jobject make_bookmark(JNIEnv* env,
                      jclass bm_cls,
                      jmethodID bm_ctor,
                      const miqu::pdf::PdfBookmark& bm) {
    jstring title = utf8_to_jstring(env, bm.title);
    jobjectArray children = env->NewObjectArray(static_cast<jsize>(bm.children.size()), bm_cls, nullptr);
    for (size_t i = 0; i < bm.children.size(); ++i) {
        jobject child = make_bookmark(env, bm_cls, bm_ctor, bm.children[i]);
        env->SetObjectArrayElement(children, static_cast<jsize>(i), child);
        env->DeleteLocalRef(child);
    }
    jobject obj = env->NewObject(bm_cls, bm_ctor, title, bm.page_index, children);
    env->DeleteLocalRef(title);
    env->DeleteLocalRef(children);
    return obj;
}

jlongArray make_open_result(JNIEnv* env, std::unique_ptr<miqu::pdf::PdfDocument> doc, miqu::pdf::PdfError err) {
    jlong vals[2];
    vals[0] = doc ? reinterpret_cast<jlong>(doc.release()) : 0L;
    vals[1] = static_cast<jlong>(err);
    jlongArray out = env->NewLongArray(2);
    env->SetLongArrayRegion(out, 0, 2, vals);
    return out;
}

} // namespace

extern "C" {

JNIEXPORT jlongArray JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeOpenPath(
    JNIEnv* env,
    jclass /*clazz*/,
    jstring path,
    jstring password) {
    auto [doc, err] = miqu::pdf::PdfDocument::open_path(
        jstring_to_utf8(env, path),
        jstring_to_utf8(env, password));
    return make_open_result(env, std::move(doc), err);
}

JNIEXPORT jlongArray JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeOpenFd(
    JNIEnv* env,
    jclass /*clazz*/,
    jint fd,
    jstring password) {
    if (fd < 0) {
        return make_open_result(env, nullptr, miqu::pdf::PdfError::IoError);
    }
    // Duplicate fd so MiquPdfDocument owns an independent descriptor while Java closes ParcelFileDescriptor.
    int dup_fd = ::dup(fd);
    if (dup_fd < 0) {
        return make_open_result(env, nullptr, miqu::pdf::PdfError::IoError);
    }
    auto [doc, err] = miqu::pdf::PdfDocument::open_fd(
        dup_fd,
        true,
        jstring_to_utf8(env, password));
    return make_open_result(env, std::move(doc), err);
}

JNIEXPORT void JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeClose(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong handle) {
    delete from_handle(handle);
}

JNIEXPORT jint JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeGetPageCount(
    JNIEnv* /*env*/,
    jclass /*clazz*/,
    jlong handle) {
    auto* doc = from_handle(handle);
    return doc ? doc->page_count() : 0;
}

JNIEXPORT jfloatArray JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeGetPageSizes(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle) {
    auto* doc = from_handle(handle);
    if (!doc) return env->NewFloatArray(0);
    auto sizes = doc->all_page_sizes();
    std::vector<jfloat> packed;
    packed.reserve(sizes.size() * 2);
    for (const auto& s : sizes) {
        packed.push_back(static_cast<jfloat>(s.width));
        packed.push_back(static_cast<jfloat>(s.height));
    }
    jfloatArray arr = env->NewFloatArray(static_cast<jsize>(packed.size()));
    if (!packed.empty()) {
        env->SetFloatArrayRegion(arr, 0, static_cast<jsize>(packed.size()), packed.data());
    }
    return arr;
}

JNIEXPORT jobjectArray JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeGetMetadata(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle) {
    jclass str_cls = env->FindClass("java/lang/String");
    jobjectArray out = env->NewObjectArray(7, str_cls, nullptr);
    auto* doc = from_handle(handle);
    if (!doc) return out;

    auto m = doc->metadata();
    const std::string fields[7] = {
        m.title, m.author, m.subject, m.keywords, m.creator, m.creation_date, m.mod_date
    };
    for (int i = 0; i < 7; ++i) {
        jstring s = utf8_to_jstring(env, fields[i]);
        env->SetObjectArrayElement(out, i, s);
        env->DeleteLocalRef(s);
    }
    return out;
}

JNIEXPORT jobjectArray JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeGetBookmarks(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle) {
    jclass bm_cls = env->FindClass("com/miqu/android/reader/pdf/MiquPdfDocument$Bookmark");
    jmethodID bm_ctor = env->GetMethodID(
        bm_cls, "<init>",
        "(Ljava/lang/String;I[Lcom/miqu/android/reader/pdf/MiquPdfDocument$Bookmark;)V");

    auto* doc = from_handle(handle);
    if (!doc) return env->NewObjectArray(0, bm_cls, nullptr);

    auto bms = doc->bookmarks();
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(bms.size()), bm_cls, nullptr);
    for (size_t i = 0; i < bms.size(); ++i) {
        jobject obj = make_bookmark(env, bm_cls, bm_ctor, bms[i]);
        env->SetObjectArrayElement(out, static_cast<jsize>(i), obj);
        env->DeleteLocalRef(obj);
    }
    return out;
}

JNIEXPORT jobjectArray JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeGetPageLinks(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jint page_index) {
    jclass link_cls = env->FindClass("com/miqu/android/reader/pdf/MiquPdfDocument$Link");
    jmethodID link_ctor = env->GetMethodID(
        link_cls, "<init>", "(Landroid/graphics/RectF;Ljava/lang/String;I)V");
    jclass rect_cls = env->FindClass("android/graphics/RectF");
    jmethodID rect_ctor = env->GetMethodID(rect_cls, "<init>", "(FFFF)V");

    auto* doc = from_handle(handle);
    if (!doc) return env->NewObjectArray(0, link_cls, nullptr);

    auto links = doc->page_links(page_index);
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(links.size()), link_cls, nullptr);
    for (size_t i = 0; i < links.size(); ++i) {
        jobject rf = make_rectf(env, rect_cls, rect_ctor, links[i].rect);
        jstring uri = utf8_to_jstring(env, links[i].uri);
        jobject obj = env->NewObject(link_cls, link_ctor, rf, uri, links[i].dest_page);
        env->SetObjectArrayElement(out, static_cast<jsize>(i), obj);
        env->DeleteLocalRef(rf);
        env->DeleteLocalRef(uri);
        env->DeleteLocalRef(obj);
    }
    return out;
}

JNIEXPORT jboolean JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeRenderPage(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jint page_index,
    jint full_page_w,
    jint full_page_h,
    jint clip_x,
    jint clip_y,
    jobject bitmap,
    jboolean night_mode) {
    auto* doc = from_handle(handle);
    if (!doc || !bitmap) return JNI_FALSE;

    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        return JNI_FALSE;
    }

    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS || !pixels) {
        return JNI_FALSE;
    }

    bool ok = doc->render_region(
        page_index,
        full_page_w,
        full_page_h,
        clip_x,
        clip_y,
        static_cast<int>(info.width),
        static_cast<int>(info.height),
        static_cast<uint8_t*>(pixels),
        static_cast<int>(info.stride),
        miqu::pdf::PixelFormat::RGBA,
        night_mode == JNI_TRUE,
        true);

    AndroidBitmap_unlockPixels(env, bitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeSearchPage(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jint page_index,
    jstring query) {
    jclass match_cls = env->FindClass("com/miqu/android/reader/pdfreader/dataclass/Matches");
    jmethodID match_ctor = env->GetMethodID(match_cls, "<init>", "(II)V");
    jfieldID ow_field = env->GetFieldID(match_cls, "originalPageWidth", "F");
    jfieldID oh_field = env->GetFieldID(match_cls, "originalPageHeight", "F");
    jmethodID add_rect = env->GetMethodID(match_cls, "addRect", "(Landroid/graphics/RectF;)V");
    jclass rect_cls = env->FindClass("android/graphics/RectF");
    jmethodID rect_ctor = env->GetMethodID(rect_cls, "<init>", "(FFFF)V");

    auto* doc = from_handle(handle);
    if (!doc) return env->NewObjectArray(0, match_cls, nullptr);

    auto matches = doc->search_page(page_index, jstring_to_utf8(env, query));
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(matches.size()), match_cls, nullptr);
    for (size_t i = 0; i < matches.size(); ++i) {
        const auto& m = matches[i];
        jobject obj = env->NewObject(match_cls, match_ctor, m.page_index, m.char_index);
        // Coordinates from miqupdf are normalized [0..1] top-down page space.
        env->SetFloatField(obj, ow_field, 1.0f);
        env->SetFloatField(obj, oh_field, 1.0f);
        for (const auto& r : m.rects) {
            jobject rf = make_rectf(env, rect_cls, rect_ctor, r);
            env->CallVoidMethod(obj, add_rect, rf);
            env->DeleteLocalRef(rf);
        }
        env->SetObjectArrayElement(out, static_cast<jsize>(i), obj);
        env->DeleteLocalRef(obj);
    }
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeExtractPageText(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jint page_index) {
    auto* doc = from_handle(handle);
    if (!doc) return utf8_to_jstring(env, "");
    return utf8_to_jstring(env, doc->extract_page_text(page_index));
}

JNIEXPORT jobject JNICALL
Java_com_miqu_android_reader_pdf_MiquPdfDocument_nativeSelectWordAt(
    JNIEnv* env,
    jclass /*clazz*/,
    jlong handle,
    jint page_index,
    jdouble norm_x,
    jdouble norm_y) {
    jclass sel_cls = env->FindClass("com/miqu/android/reader/pdf/MiquPdfDocument$Selection");
    jmethodID sel_ctor = env->GetMethodID(
        sel_cls, "<init>", "(ILjava/lang/String;[Landroid/graphics/RectF;)V");
    jclass rect_cls = env->FindClass("android/graphics/RectF");
    jmethodID rect_ctor = env->GetMethodID(rect_cls, "<init>", "(FFFF)V");

    auto* doc = from_handle(handle);
    if (!doc) return nullptr;

    auto sel = doc->select_word_at(page_index, norm_x, norm_y);
    if (sel.text.empty() || sel.rects.empty()) return nullptr;

    jobjectArray rects = env->NewObjectArray(static_cast<jsize>(sel.rects.size()), rect_cls, nullptr);
    for (size_t i = 0; i < sel.rects.size(); ++i) {
        jobject rf = make_rectf(env, rect_cls, rect_ctor, sel.rects[i]);
        env->SetObjectArrayElement(rects, static_cast<jsize>(i), rf);
        env->DeleteLocalRef(rf);
    }
    jstring txt = utf8_to_jstring(env, sel.text);
    jobject out = env->NewObject(sel_cls, sel_ctor, sel.page_index, txt, rects);
    env->DeleteLocalRef(txt);
    env->DeleteLocalRef(rects);
    return out;
}

} // extern "C"
