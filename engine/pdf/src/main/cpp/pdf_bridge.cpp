#include <jni.h>
#include <android/bitmap.h>
#include <unistd.h>
#include <sys/stat.h>
#include <cerrno>
#include <cmath>
#include <cstring>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include <set>
#include <functional>
#include <qpdf/QPDF.hh>
#include <qpdf/QPDFExc.hh>
#include <qpdf/QPDFPageDocumentHelper.hh>
#include <qpdf/QPDFPageObjectHelper.hh>
#include <qpdf/QPDFAnnotationObjectHelper.hh>
#include <qpdf/QPDFWriter.hh>
#include <qpdf/QPDFMatrix.hh>
#include <qpdf/global.hh>
#include <qpdf/Pipeline.hh>
#include "fpdfview.h"
#include "fpdf_text.h"
#include "fpdf_edit.h"
#include "fpdf_save.h"

namespace {
constexpr size_t MaxInput = 64 * 1024 * 1024;
constexpr size_t MaxRequest = 64 * 1024 * 1024;
constexpr size_t MaxOutput = 256 * 1024 * 1024;
constexpr int MaxPages = 500;
constexpr int MaxChars = 20000;
struct Failure : std::runtime_error { using std::runtime_error::runtime_error; };
void require(bool value, const char* reason) { if (!value) throw Failure(reason); }
std::once_flag init;
void initialize() { std::call_once(init, [] { FPDF_InitLibrary(); }); }
std::vector<char> readFile(int fd, size_t maximum) {
    struct stat st{};
    require(fstat(fd, &st) == 0, "IO");
    require(S_ISREG(st.st_mode) && st.st_size > 0 && uint64_t(st.st_size) <= maximum, "LIMIT");
    std::vector<char> bytes(size_t(st.st_size));
    size_t done = 0;
    while (done < bytes.size()) {
        auto n = pread(fd, bytes.data() + done, bytes.size() - done, off_t(done));
        if (n < 0 && errno == EINTR) continue;
        require(n > 0, "IO"); done += size_t(n);
    }
    return bytes;
}
struct PageInfo {
    double l, b, r, t, unit, w, h;
    int rotation;
    std::vector<double> values;
    std::pair<double, double> toDocument(double x, double y) const {
        switch (rotation) {
            case 90: return {(y-b)*unit, (x-l)*unit};
            case 180: return {(r-x)*unit, (y-b)*unit};
            case 270: return {(t-y)*unit, (r-x)*unit};
            default: return {(x-l)*unit, (t-y)*unit};
        }
    }
};
struct Source {
    std::vector<char> bytes;
    QPDF pdf;
    std::vector<QPDFPageObjectHelper> pages;
    std::vector<PageInfo> metadata;
    explicit Source(int fd,size_t pageLimit=MaxPages) : Source(readFile(fd, MaxInput),pageLimit) {}
    explicit Source(std::vector<char> input,size_t pageLimit=MaxPages) : bytes(std::move(input)) {
        pdf.setSuppressWarnings(true);
        pdf.setAttemptRecovery(false);
        pdf.setMaxWarnings(0);
        pdf.processMemoryFile("private PDF", bytes.data(), bytes.size());
        require(!pdf.isEncrypted(), "ENCRYPTED");
        auto root = pdf.getRoot();
        require(root.getKey("/AcroForm").isNull(), "FORMS");
        require(root.getKey("/Names").isNull() && root.getKey("/Dests").isNull() &&
            root.getKey("/OCProperties").isNull() && root.getKey("/Collection").isNull(), "UNSUPPORTED");
        require(root.getKey("/OpenAction").isNull() && root.getKey("/AA").isNull() &&
            root.getKey("/Names").getKeyIfDict("/JavaScript").isNull(), "UNSUPPORTED");
        pages = QPDFPageDocumentHelper::get(pdf).getAllPages();
        require(!pages.empty() && pages.size() <= pageLimit, "LIMIT");
        for (auto& ph : pages) {
            auto page = ph.getObjectHandle();
            require(page.getKey("/AA").isNull(), "UNSUPPORTED");
            auto annots = page.getKey("/Annots");
            if (annots.isArray()) {
                require(annots.getArrayNItems() <= 10000, "LIMIT");
                for (auto annot : annots.aitems()) {
                    auto kind = annot.getKey("/Subtype");
                    require(kind.isName(), "INVALID");
                    auto name = kind.getName();
                    require(name != "/Widget", "FORMS");
                    require(name == "/Square" || name == "/Circle" || name == "/Highlight" ||
                        name == "/Ink" || name == "/Line" || name == "/Polygon" ||
                        name == "/PolyLine" || name == "/Text" || name == "/FreeText" ||
                        name == "/Link" || name == "/Underline" || name == "/StrikeOut" ||
                        name == "/Squiggly" || name == "/Stamp" || name == "/Popup" ||
                        name == "/Caret", "UNSUPPORTED");
                    require(annot.getKey("/AA").isNull(), "UNSUPPORTED");
                    auto action = annot.getKey("/A");
                    require(action.isNull() || action.getKey("/S").isNameAndEquals("/URI") ||
                        action.getKey("/S").isNameAndEquals("/GoTo"), "UNSUPPORTED");
                }
            }
            auto media = ph.getMediaBox().getArrayAsRectangle();
            auto crop = ph.getCropBox().getArrayAsRectangle();
            auto rot = ph.getAttribute("/Rotate", false);
            require(rot.isNull() || rot.isInteger(), "INVALID");
            int angle = rot.isNull() ? 0 : rot.getIntValueAsInt();
            require(angle % 90 == 0, "UNSUPPORTED");
            angle = (angle % 360 + 360) % 360;
            auto u = page.getKey("/UserUnit");
            require(u.isNull() || u.isNumber(), "INVALID");
            double unit = u.isNull() ? 1.0 : u.getNumericValue();
            PageInfo info{std::max(crop.llx, media.llx), std::max(crop.lly, media.lly),
                std::min(crop.urx, media.urx), std::min(crop.ury, media.ury), unit, 0, 0, angle, {}};
            info.w = (info.r-info.l)*unit; info.h = (info.t-info.b)*unit;
            require(std::isfinite(unit) && unit > 0 && std::isfinite(info.w) &&
                std::isfinite(info.h) && info.w > 0 && info.h > 0 &&
                info.w <= 14400 && info.h <= 14400, "LIMIT");
            if (angle == 90 || angle == 270) std::swap(info.w, info.h);
            info.values = {media.llx, media.lly, media.urx, media.ury,
                crop.llx, crop.lly, crop.urx, crop.ury, double(angle), unit, info.w, info.h};
            metadata.push_back(info);
        }
    }
};
// QPDF's pinned 12.4 limits also apply before lazy object/xref streams reach our visitor.
namespace CachePolicy=qpdf::global::limits;
struct CacheLimits {
    uint32_t nesting=CachePolicy::parser_max_nesting(),container=CachePolicy::parser_max_container_size();
    uint32_t filters=CachePolicy::max_stream_filters(),flate=CachePolicy::flate_max_memory(),png=CachePolicy::png_max_memory();
    uint32_t runLength=CachePolicy::run_length_max_memory(),tiff=CachePolicy::tiff_max_memory(),dct=CachePolicy::dct_max_memory();
    CacheLimits() {
        CachePolicy::parser_max_nesting(64);CachePolicy::parser_max_container_size(100000);CachePolicy::max_stream_filters(8);
        CachePolicy::flate_max_memory(16*1024*1024);CachePolicy::png_max_memory(16*1024*1024);
        CachePolicy::run_length_max_memory(16*1024*1024);CachePolicy::tiff_max_memory(16*1024*1024);CachePolicy::dct_max_memory(16*1024*1024);
    }
    ~CacheLimits() {
        CachePolicy::parser_max_nesting(nesting);CachePolicy::parser_max_container_size(container);CachePolicy::max_stream_filters(filters);
        CachePolicy::flate_max_memory(flate);CachePolicy::png_max_memory(png);CachePolicy::run_length_max_memory(runLength);
        CachePolicy::tiff_max_memory(tiff);CachePolicy::dct_max_memory(dct);
    }
};
// Closed cache boundary: one passive page, no external references, bounded streamed decoding.
void validateFormulaCache(Source& source,size_t& decodedBytes,size_t& imagePixels) {
    require(source.pages.size()==1,"UNSUPPORTED");
    auto annots=source.pages[0].getObjectHandle().getKey("/Annots");
    require(annots.isNull() || (annots.isArray() && annots.getArrayNItems()==0),"UNSUPPORTED");
    class Sink:public Pipeline {
        size_t& total;
    public:
        explicit Sink(size_t& value):Pipeline("bounded formula validation",nullptr),total(value) {}
        void write(unsigned char const*,size_t length) override {
            require(length<=64*1024*1024-total,"LIMIT");total+=length;
        }
        void finish() override {}
    } sink(decodedBytes);
    std::set<QPDFObjGen> visited;size_t objects=0;
    std::function<void(QPDFObjectHandle,int)> visit=[&](QPDFObjectHandle object,int depth) {
        require(depth<=64 && ++objects<=100000,"LIMIT");
        if(object.isIndirect() && !visited.insert(object.getObjGen()).second)return;
        if(object.isArray()) {
            require(object.getArrayNItems()<=100000,"LIMIT");
            for(auto item:object.aitems())visit(item,depth+1);
            return;
        }
        if(!object.isDictionary() && !object.isStream())return;
        auto dictionary=object.isStream() ? object.getDict() : object;
        for(auto key:{"/JS","/JavaScript","/AA","/OpenAction","/EmbeddedFiles","/EF","/Ref","/RichMediaContent"})require(dictionary.getKey(key).isNull(),"UNSUPPORTED");
        require(!dictionary.getKey("/Type").isNameAndEquals("/Filespec") && !dictionary.getKey("/Type").isNameAndEquals("/EmbeddedFile"),"UNSUPPORTED");
        require(!dictionary.getKey("/F").isString(),"UNSUPPORTED");
        auto action=dictionary.getKey("/S");
        for(auto name:{"/JavaScript","/Launch","/GoToR","/URI","/SubmitForm","/ImportData"})require(!action.isNameAndEquals(name),"UNSUPPORTED");
        if(dictionary.getKey("/Subtype").isNameAndEquals("/Image")) {
            auto w=dictionary.getKey("/Width");auto h=dictionary.getKey("/Height");
            require(w.isInteger() && h.isInteger(),"INVALID");
            auto width=w.getIntValue();auto height=h.getIntValue();
            require(width>0 && width<=8192 && height>0 && height<=8192 && width*height<=4*1024*1024,"LIMIT");
            imagePixels+=size_t(width*height);require(imagePixels<=16*1024*1024,"LIMIT");
        }
        if(dictionary.getKey("/Type").isNameAndEquals("/Font")) {
            auto subtype=dictionary.getKey("/Subtype");
            if(!subtype.isNameAndEquals("/Type0") && !subtype.isNameAndEquals("/Type3")) {
                auto descriptor=dictionary.getKey("/FontDescriptor");
                require(descriptor.isDictionary() &&
                    (descriptor.getKey("/FontFile").isStream() || descriptor.getKey("/FontFile2").isStream() || descriptor.getKey("/FontFile3").isStream()),"UNSUPPORTED");
            }
        }
        auto columns=dictionary.getKey("/Columns");auto colors=dictionary.getKey("/Colors");auto bits=dictionary.getKey("/BitsPerComponent");
        require(columns.isNull() || (columns.isInteger() && columns.getIntValue()>0 && columns.getIntValue()<=8192),"LIMIT");
        require(colors.isNull() || (colors.isInteger() && colors.getIntValue()>0 && colors.getIntValue()<=4),"LIMIT");
        require(bits.isNull() || (bits.isInteger() && bits.getIntValue()>0 && bits.getIntValue()<=8),"LIMIT");
        for(auto const& key:dictionary.getKeys())visit(dictionary.getKey(key),depth+1);
        if(object.isStream()) {
            require(dictionary.getKey("/F").isNull() && dictionary.getKey("/FFilter").isNull(),"UNSUPPORTED");
            auto filter=dictionary.getKey("/Filter");
            const std::set<std::string> allowed={"/FlateDecode","/ASCIIHexDecode","/ASCII85Decode","/RunLengthDecode","/LZWDecode"};
            auto checkFilter=[&](QPDFObjectHandle f) { require(f.isName() && allowed.count(f.getName())>0,"UNSUPPORTED"); };
            if(filter.isArray()) { require(filter.getArrayNItems()<=8,"LIMIT");for(auto item:filter.aitems())checkFilter(item); }
            else if(!filter.isNull())checkFilter(filter);
            bool filtering=false;require(object.pipeStreamData(&sink,&filtering,0,qpdf_dl_all),"INVALID");
        }
    };
    auto all=source.pdf.getAllObjects();require(all.size()<=100000,"LIMIT");
    for(auto object:all)visit(object,0);
    require(!source.pdf.anyWarnings(),"INVALID");
}
struct Document {
    FPDF_DOCUMENT value;
    explicit Document(const std::vector<char>& b) {
        initialize(); value = FPDF_LoadMemDocument64(b.data(), b.size(), nullptr);
        require(value != nullptr, "INVALID");
    }
    Document() { initialize(); value = FPDF_CreateNewDocument(); require(value, "LIMIT"); }
    ~Document() { FPDF_CloseDocument(value); }
};
// Confined to the isolated reader's single executor thread. PDFium borrows
// the bytes until Document destruction. Discard QPDF's parse tree after validation.
struct Reader {
    struct stat identity;
    std::vector<char> bytes;
    std::vector<PageInfo> metadata;
    Document document;

    Reader(struct stat stamp, Source&& source)
        : identity(stamp), bytes(std::move(source.bytes)), metadata(std::move(source.metadata)), document(bytes) {}

    bool matches(const struct stat& other) const {
        return identity.st_dev == other.st_dev && identity.st_ino == other.st_ino &&
            identity.st_size == other.st_size &&
            identity.st_mtim.tv_sec == other.st_mtim.tv_sec && identity.st_mtim.tv_nsec == other.st_mtim.tv_nsec &&
            identity.st_ctim.tv_sec == other.st_ctim.tv_sec && identity.st_ctim.tv_nsec == other.st_ctim.tv_nsec;
    }
};
thread_local std::unique_ptr<Reader> reader;
struct Page {
    FPDF_PAGE value;
    Page(FPDF_DOCUMENT doc, int index) : value(FPDF_LoadPage(doc, index)) { require(value, "INVALID"); }
    explicit Page(FPDF_PAGE p) : value(p) { require(value, "INVALID"); }
    ~Page() { FPDF_ClosePage(value); }
};
struct TextPage {
    FPDF_TEXTPAGE value;
    explicit TextPage(FPDF_PAGE p) : value(FPDFText_LoadPage(p)) { require(value, "INVALID"); }
    ~TextPage() { FPDFText_ClosePage(value); }
};
void throwJava(JNIEnv* env) {
    const char* code = "INVALID";
    try { throw; }
    catch (const Failure& e) { code = e.what(); }
    catch (const QPDFExc& e) { code = e.getErrorCode() == qpdf_e_password ? "ENCRYPTED" : "INVALID"; }
    catch (const std::bad_alloc&) { code = "LIMIT"; }
    catch (const std::exception&) { code = "INVALID"; }
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), code);
}
jdoubleArray array(JNIEnv* env, const std::vector<double>& values) {
    auto result = env->NewDoubleArray(jsize(values.size()));
    if (result) env->SetDoubleArrayRegion(result, 0, jsize(values.size()), values.data());
    return result;
}
struct Request {
    std::vector<char> bytes;
    size_t offset = 0;
    explicit Request(int fd) : bytes(readFile(fd, MaxRequest)) {}
    uint32_t integer() {
        require(offset + 4 <= bytes.size(), "INVALID");
        uint32_t result = 0;
        for (int i = 0; i < 4; ++i) result = (result << 8) | uint8_t(bytes[offset++]);
        return result;
    }
    float real() {
        auto bits = integer(); float result; std::memcpy(&result, &bits, 4);
        require(std::isfinite(result) && std::abs(result) <= 1000000, "LIMIT"); return result;
    }
};
struct MemoryWriter : FPDF_FILEWRITE {
    std::vector<char> data;
    MemoryWriter() {
        version = 1;
        WriteBlock = [](FPDF_FILEWRITE* base, const void* bytes, unsigned long size) -> int {
            auto self = static_cast<MemoryWriter*>(base);
            if (size > MaxOutput - self->data.size()) return 0;
            try {
                const char* p = static_cast<const char*>(bytes);
                self->data.insert(self->data.end(), p, p+size); return 1;
            } catch (...) { return 0; } // C callbacks must not propagate C++ exceptions.
        };
    }
};
// PDFium generates missing vector appearances during annotation rendering. Copy
// only those appearances back into QPDF, preserving original page content/boxes.
// The 1x1 bitmap is discarded; exported annotations are never rasterized.
void prepareAnnotationAppearances(Source& source) {
    std::vector<size_t> needed;
    auto needsAppearance=[](QPDFObjectHandle annotation) {
        QPDFAnnotationObjectHelper helper(annotation);
        return (helper.getFlags() & (an_invisible | an_hidden | an_no_view))==0 &&
            helper.getSubtype()!="/Link" && helper.getSubtype()!="/Popup" &&
            helper.getAppearanceStream("/N").isNull();
    };
    for(size_t i=0;i<source.pages.size();++i) {
        auto annotations=source.pages[i].getObjectHandle().getKey("/Annots");
        if(annotations.isArray()) for(auto annotation:annotations.aitems()) {
            if(needsAppearance(annotation)) { needed.push_back(i);break; }
        }
    }
    if(needed.empty())return;
    Document document(source.bytes);
    auto bitmap=FPDFBitmap_Create(1,1,0);require(bitmap,"LIMIT");
    try {
        for(auto index:needed) {
            Page page(document.value,int(index));
            FPDF_RenderPageBitmap(bitmap,page.value,0,0,1,1,0,FPDF_ANNOT);
        }
    } catch(...) { FPDFBitmap_Destroy(bitmap);throw; }
    FPDFBitmap_Destroy(bitmap);
    MemoryWriter bytes;require(FPDF_SaveAsCopy(document.value,&bytes,FPDF_NO_INCREMENTAL),"IO");
    QPDF generated;generated.setSuppressWarnings(true);generated.setAttemptRecovery(false);
    generated.processMemoryFile("private annotation appearances",bytes.data.data(),bytes.data.size());
    generated.setImmediateCopyFrom(true);
    auto pages=QPDFPageDocumentHelper::get(generated).getAllPages();
    for(auto index:needed) {
        auto original=source.pages[index].getObjectHandle().getKey("/Annots");
        auto updated=pages[index].getObjectHandle().getKey("/Annots");
        require(updated.isArray() && updated.getArrayNItems()==original.getArrayNItems(),"INVALID");
        for(int i=0;i<original.getArrayNItems();++i) {
            auto annotation=original.getArrayItem(i);
            if(!needsAppearance(annotation))continue;
            auto replacement=updated.getArrayItem(i);
            require(QPDFAnnotationObjectHelper(replacement).getAppearanceStream("/N").isStream(),"UNSUPPORTED");
            auto appearance=replacement.getKey("/AP");
            if(!appearance.isIndirect())appearance=generated.makeIndirectObject(appearance);
            annotation.replaceKey("/AP",source.pdf.copyForeignObject(appearance));
        }
    }
}

class Output : public Pipeline {
    int fd;
    size_t total = 0;
public:
    explicit Output(int descriptor) : Pipeline("private output", nullptr), fd(descriptor) {}
    void write(unsigned char const* data, size_t length) override {
        require(length <= MaxOutput-total, "LIMIT"); total += length;
        while (length) {
            auto n = ::write(fd, data, length);
            if (n < 0 && errno == EINTR) continue;
            require(n > 0, "IO"); data += n; length -= size_t(n);
        }
    }
    void finish() override { require(fsync(fd) == 0, "IO"); }
};
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_inspect(JNIEnv* env, jobject, jint fd) {
    try {
        Source src(fd); std::vector<double> values;
        for (auto& info : src.metadata) values.insert(values.end(), info.values.begin(), info.values.end());
        return array(env, values);
    } catch (...) { throwJava(env); return nullptr; }
}
extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_inspectFormula(JNIEnv* env,jobject,jint fd) {
    try {
        CacheLimits limits;Source source(fd);size_t decoded=0,pixels=0;validateFormulaCache(source,decoded,pixels);
        auto values=source.metadata[0].values;values.push_back(double(decoded));values.push_back(double(pixels));
        return array(env,values);
    } catch(...) { throwJava(env);return nullptr; }
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_prepareReader(JNIEnv* env, jobject, jint fd) {
    try {
        struct stat stamp{};
        require(fstat(fd, &stamp) == 0, "IO");
        if (reader && reader->matches(stamp)) return JNI_TRUE;
        reader.reset();
        reader = std::make_unique<Reader>(stamp, Source(fd));
        return JNI_FALSE;
    } catch (...) { throwJava(env); return JNI_FALSE; }
}
extern "C" JNIEXPORT void JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_closeReader(JNIEnv*, jobject) {
    reader.reset();
}
extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_text(JNIEnv* env, jobject, jint index) {
    try {
        require(reader && index >= 0 && size_t(index) < reader->metadata.size(), "INVALID");
        Page page(reader->document.value, index); TextPage text(page.value);
        int count = FPDFText_CountChars(text.value); require(count >= 0 && count <= MaxChars, "LIMIT");
        std::vector<double> result; result.reserve(size_t(count)*5);
        const auto& info = reader->metadata[index];
        for (int i = 0; i < count; ++i) {
            auto scalar = FPDFText_GetUnicode(text.value, i);
            double l, r, b, t;
            require(FPDFText_GetCharBox(text.value, i, &l, &r, &b, &t), "INVALID");
            auto p1 = info.toDocument(l,b); auto p2 = info.toDocument(r,t);
            result.insert(result.end(), {double(scalar), std::min(p1.first,p2.first),
                std::min(p1.second,p2.second), std::max(p1.first,p2.first), std::max(p1.second,p2.second)});
        }
        return array(env,result);
    } catch (...) { throwJava(env); return nullptr; }
}
extern "C" JNIEXPORT void JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_render(JNIEnv* env, jobject, jint fd, jint index, jobject bitmap, jboolean transparent, jboolean session) {
    try {
        std::unique_ptr<CacheLimits> limits;if(transparent)limits=std::make_unique<CacheLimits>();
        std::unique_ptr<Reader> standalone;
        if (!session) {
            struct stat unused{};
            standalone = std::make_unique<Reader>(unused, Source(fd));
        }
        const auto& active = session ? reader : standalone;
        require(active && index >= 0 && size_t(index) < active->metadata.size(), "INVALID");
        Page page(active->document.value, index);
        AndroidBitmapInfo info{};
        require(AndroidBitmap_getInfo(env,bitmap,&info) == ANDROID_BITMAP_RESULT_SUCCESS &&
            info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 && info.width <= 2048 && info.height <= 2048, "LIMIT");
        void* pixels = nullptr;
        require(AndroidBitmap_lockPixels(env,bitmap,&pixels) == ANDROID_BITMAP_RESULT_SUCCESS, "IO");
        auto target = FPDFBitmap_CreateEx(int(info.width),int(info.height),FPDFBitmap_BGRA,pixels,int(info.stride));
        if (!target) { AndroidBitmap_unlockPixels(env,bitmap); throw Failure("LIMIT"); }
        FPDFBitmap_FillRect(target,0,0,int(info.width),int(info.height),transparent ? 0x00000000 : 0xffffffff);
        FPDF_RenderPageBitmap(target,page.value,0,0,int(info.width),int(info.height),0,FPDF_ANNOT|FPDF_REVERSE_BYTE_ORDER|(session ? FPDF_RENDER_LIMITEDIMAGECACHE : 0));
        FPDFBitmap_Destroy(target);
        AndroidBitmap_unlockPixels(env,bitmap);
    } catch (...) { throwJava(env); }
}
extern "C" JNIEXPORT void JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_export(JNIEnv* env, jobject, jint fd, jint requestFd, jint outputFd) {
    try {
        Request request(requestFd);
        auto magic=request.integer(); require(magic==0x50444631 || magic==0x50444632 || magic==0x50444633 || magic==0x50444634,"INVALID");
        auto mode=(magic==0x50444633 || magic==0x50444634) ? request.integer() : 2; require(mode<=2,"INVALID");
        auto count=request.integer(); require(count>0 && count<=MaxPages,"LIMIT");
        std::unique_ptr<Source> src;
        if(magic==0x50444631) { src=std::make_unique<Source>(fd); require(count==src->pages.size(),"INVALID"); }
        std::vector<int> sourceIndices;
        Document ink;
        Document paper;
        std::vector<int> paperIndices;
        int paperCount=0;
        std::vector<bool> hasInk;
        for (size_t index=0; index<count; ++index) {
            int sourceIndex=int(index); int pattern=0; float spacing=24; uint32_t paperColor=0xffd7dee8;
            PageInfo info{};
            if(magic!=0x50444631) {
                sourceIndex=static_cast<int32_t>(request.integer());
                info.w=request.real();info.h=request.real();
                require(info.w>0 && info.w<=14400 && info.h>0 && info.h<=14400,"LIMIT");
                pattern=int(request.integer());spacing=request.real();paperColor=request.integer();
                require(pattern>=0 && pattern<=2 && spacing>=1,"INVALID");
                if(sourceIndex>=0 && !src) src=std::make_unique<Source>(fd);
            }
            if(sourceIndex>=0) {
                require(src && size_t(sourceIndex)<src->pages.size(),"INVALID");
                if(magic!=0x50444631) require(std::abs(info.w-src->metadata[sourceIndex].w)<0.01 && std::abs(info.h-src->metadata[sourceIndex].h)<0.01,"INVALID");
                info=src->metadata[sourceIndex];
            }
            sourceIndices.push_back(sourceIndex);
            Page page(FPDFPage_New(ink.value,int(index),info.w,info.h));
            std::unique_ptr<Page> paperPage;
            paperIndices.push_back(sourceIndex<0 ? paperCount : -1);
            if(sourceIndex<0)paperPage=std::make_unique<Page>(FPDFPage_New(paper.value,paperCount++,info.w,info.h));
            if(sourceIndex<0 && pattern>0) {
                auto line=[&](float x1,float y1,float x2,float y2) {
                    auto path=FPDFPageObj_CreateNewPath(x1,y1);require(path,"LIMIT");
                    if(!FPDFPath_LineTo(path,x2,y2) || !FPDFPageObj_SetStrokeColor(path,(paperColor>>16)&255,(paperColor>>8)&255,paperColor&255,(paperColor>>24)&255) ||
                        !FPDFPageObj_SetStrokeWidth(path,0.6f) || !FPDFPath_SetDrawMode(path,0,1)) { FPDFPageObj_Destroy(path); throw Failure("INVALID"); }
                    FPDFPage_InsertObject(paperPage->value,path);
                };
                for(float y=spacing;y<info.h;y+=spacing) line(0,float(info.h)-y,float(info.w),float(info.h)-y);
                if(pattern==2) for(float x=spacing;x<info.w;x+=spacing) line(x,0,x,float(info.h));
            }
            auto shapes = request.integer(); require(shapes <= 10000, "LIMIT"); hasInk.push_back(shapes > 0);
            if(magic==0x50444634)require(shapes<=1,"INVALID");
            for (uint32_t shape=0; shape<shapes && magic!=0x50444634; ++shape) {
                auto argb = request.integer(); auto contours = request.integer();
                require(contours > 0 && contours <= 10000, "LIMIT");
                FPDF_PAGEOBJECT path = nullptr;
                try {
                    for (uint32_t contour=0; contour<contours; ++contour) {
                        auto vertices = request.integer(); require(vertices >= 3 && vertices <= 1000000, "LIMIT");
                        float x = request.real(), y = float(info.h)-request.real();
                        if (!path) path = FPDFPageObj_CreateNewPath(x,y);
                        else require(FPDFPath_MoveTo(path,x,y), "INVALID");
                        require(path, "LIMIT");
                        for (uint32_t vertex=1; vertex<vertices; ++vertex) {
                            x=request.real(); y=float(info.h)-request.real();
                            require(FPDFPath_LineTo(path,x,y), "INVALID");
                        }
                        require(FPDFPath_Close(path), "INVALID");
                    }
                    require(FPDFPageObj_SetFillColor(path,(argb>>16)&255,(argb>>8)&255,argb&255,(argb>>24)&255), "INVALID");
                    require(FPDFPath_SetDrawMode(path,FPDF_FILLMODE_WINDING,0), "INVALID");
                    FPDFPage_InsertObject(page.value,path); path=nullptr;
                } catch (...) { if (path) FPDFPageObj_Destroy(path); throw; }
            }
            require(FPDFPage_GenerateContent(page.value), "INVALID");
            if(paperPage)require(FPDFPage_GenerateContent(paperPage->value),"INVALID");
        }
        MemoryWriter buffer;
        if(magic==0x50444634) {
            auto length=request.integer();require(length>0 && length<=MaxRequest && length<=request.bytes.size()-request.offset,"LIMIT");
            buffer.data.assign(request.bytes.begin()+request.offset,request.bytes.begin()+request.offset+length);request.offset+=length;
        } else require(FPDF_SaveAsCopy(ink.value,&buffer,FPDF_NO_INCREMENTAL), "IO");
        require(request.offset == request.bytes.size(), "INVALID");
        QPDF overlay; overlay.setSuppressWarnings(true); overlay.setAttemptRecovery(false);
        overlay.processMemoryFile("private vector overlay",buffer.data.data(),buffer.data.size());
        require(!overlay.isEncrypted() && overlay.getRoot().getKey("/AcroForm").isNull() && overlay.getRoot().getKey("/OpenAction").isNull(),"INVALID");
        auto overlayPages = QPDFPageDocumentHelper::get(overlay).getAllPages();
        require(overlayPages.size()==count && !overlay.anyWarnings(),"INVALID");
        MemoryWriter paperBytes;
        QPDF paperPdf;std::vector<QPDFPageObjectHelper> paperPages;
        if(paperCount>0) {
            require(FPDF_SaveAsCopy(paper.value,&paperBytes,FPDF_NO_INCREMENTAL),"IO");
            paperPdf.setSuppressWarnings(true);paperPdf.setAttemptRecovery(false);
            paperPdf.processMemoryFile("private vector paper",paperBytes.data.data(),paperBytes.data.size());
            paperPages=QPDFPageDocumentHelper::get(paperPdf).getAllPages();
        }
        if(mode==0 && src)prepareAnnotationAppearances(*src);
        // QPDF owns page structure/copying. PDFium only constructs vector overlay pages.
        QPDF result; result.emptyPDF();
        auto& dest = QPDFPageDocumentHelper::get(result);
        for(size_t i=0;i<count;++i) {
            if(sourceIndices[i]>=0) dest.addPage(src->pages[sourceIndices[i]],false);
            else dest.addPage(paperPages[paperIndices[i]],false);
        }
        if(mode==0) {
            dest.flattenAnnotations(0,an_invisible | an_hidden | an_no_view);
            require(!result.anyWarnings(),"UNSUPPORTED");
        }
        auto pages = dest.getAllPages();
        for (size_t i=0; i<pages.size(); ++i) {
            if (!hasInk[i]) continue;
            auto& page = pages[i];
            auto form = result.copyForeignObject(overlayPages[i].getFormXObjectForPage());
            auto resources = page.getAttribute("/Resources",true);
            int suffix=1; auto name=resources.getUniqueResourceName("/NoteInk",suffix);
            auto content=page.placeFormXObject(form,name,page.getCropBox().getArrayAsRectangle(),true,true,true);
            require(!content.empty(), "INVALID");
            resources.mergeResources(QPDFObjectHandle::parse("<< /XObject << >> >>"));
            resources.getKey("/XObject").replaceKey(name,form);
            auto existing=page.getObjectHandle().getKey("/Annots");
            if(mode==1 || (mode==2 && existing.isArray() && existing.getArrayNItems()>0)) {
                // Keep original static annotations intact, with handwriting above them.
                // A printable vector Stamp appearance avoids rasterizing their appearance
                // or hiding it beneath PDF annotation rendering order.
                auto appearance=result.newStream(content);
                auto dict=appearance.getDict();
                dict.replaceKey("/Type",QPDFObjectHandle::newName("/XObject"));
                dict.replaceKey("/Subtype",QPDFObjectHandle::newName("/Form"));
                auto box=page.getCropBox();
                dict.replaceKey("/BBox",box);dict.replaceKey("/Resources",resources);
                auto stamp=QPDFObjectHandle::parse("<< /Type /Annot /Subtype /Stamp /F 4 /AP << >> >>");
                stamp.replaceKey("/Rect",box);stamp.getKey("/AP").replaceKey("/N",appearance);
                if(!existing.isArray()) {
                    existing=QPDFObjectHandle::newArray();page.getObjectHandle().replaceKey("/Annots",existing);
                }
                existing.appendItem(result.makeIndirectObject(stamp));
            } else {
                page.addPageContents(result.newStream("q\n"),true);
                page.addPageContents(result.newStream("\nQ\n"+content),false);
            }
        }
        require(ftruncate(outputFd,0)==0 && lseek(outputFd,0,SEEK_SET)==0, "IO");
        Output output(outputFd); QPDFWriter writer(result);
        writer.setOutputPipeline(&output); writer.write();
    } catch (...) { throwJava(env); }
}

// Bounded private overlay composition. Formula caches stay vector Form XObjects in visual order.
extern "C" JNIEXPORT void JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_compose(JNIEnv* env, jobject, jint fd, jint requestFd, jint outputFd) {
    try {
        CacheLimits limits;
        Source segments(fd,10000);
        Request request(requestFd);
        require(request.integer()==0x4e544f31,"INVALID");
        auto count=request.integer();require(count>0 && count<=MaxPages,"LIMIT");
        struct Part { uint32_t kind,index; float x,y,w,h; };
        struct OverlayPage { float w,h;std::vector<Part> parts; };
        std::vector<OverlayPage> descriptions;
        size_t totalParts=0;
        for(uint32_t i=0;i<count;++i) {
            OverlayPage description;description.w=request.real();description.h=request.real();
            require(description.w>0 && description.h>0,"INVALID");
            auto partCount=request.integer();require(partCount>0 && partCount<=10000 && totalParts+partCount<=10000,"LIMIT");totalParts+=partCount;
            for(uint32_t p=0;p<partCount;++p) {
                Part part;part.kind=request.integer();part.index=request.integer();part.x=request.real();part.y=request.real();part.w=request.real();part.h=request.real();
                require(part.kind<=1 && part.w>0 && part.h>0,"INVALID");
                description.parts.push_back(part);
            }
            descriptions.push_back(std::move(description));
        }
        auto caches=request.integer();require(caches<=500,"LIMIT");
        std::vector<std::unique_ptr<Source>> formulas;
        size_t totalCacheBytes=0,decodedBytes=0,imagePixels=0;
        for(uint32_t i=0;i<caches;++i) {
            auto length=request.integer();require(length>0 && length<=12*1024*1024 && length<=request.bytes.size()-request.offset,"LIMIT");
            totalCacheBytes+=length;require(totalCacheBytes<=48*1024*1024,"LIMIT");
            std::vector<char> bytes(request.bytes.begin()+request.offset,request.bytes.begin()+request.offset+length);request.offset+=length;
            auto source=std::make_unique<Source>(std::move(bytes));validateFormulaCache(*source,decodedBytes,imagePixels);
            formulas.push_back(std::move(source));
        }
        require(request.offset==request.bytes.size(),"INVALID");
        QPDF result;result.emptyPDF();
        auto& destination=QPDFPageDocumentHelper::get(result);
        for(auto& description:descriptions) {
            auto pageObject=QPDFObjectHandle::newDictionary();
            pageObject.replaceKey("/Type",QPDFObjectHandle::newName("/Page"));
            pageObject.replaceKey("/MediaBox",QPDFObjectHandle::newArray(QPDFObjectHandle::Rectangle(0,0,description.w,description.h)));
            auto resources=QPDFObjectHandle::parse("<< /XObject << >> >>");pageObject.replaceKey("/Resources",resources);
            pageObject.replaceKey("/Contents",result.newStream(""));
            pageObject=result.makeIndirectObject(pageObject);
            QPDFPageObjectHelper page(pageObject);
            destination.addPage(page,false);
            for(auto& part:description.parts) {
                require(part.kind==0 ? part.index<segments.pages.size() : part.index<formulas.size(),"INVALID");
                auto& sourcePage=part.kind==0 ? segments.pages[part.index] : formulas[part.index]->pages[0];
                auto form=result.copyForeignObject(sourcePage.getFormXObjectForPage());
                auto dict=form.getDict();auto box=dict.getKey("/BBox").getArrayAsRectangle();
                auto matrix=dict.getKey("/Matrix");
                if(matrix.isArray())box=QPDFMatrix(matrix.getArrayAsMatrix()).transformRectangle(box);
                require(std::isfinite(box.llx) && std::isfinite(box.lly) && box.urx>box.llx && box.ury>box.lly,"INVALID");
                const double sx=part.w/(box.urx-box.llx),sy=part.h/(box.ury-box.lly);
                const double bottom=description.h-part.y-part.h;
                QPDFMatrix placement(sx,0,0,sy,part.x-sx*box.llx,bottom-sy*box.lly);
                int suffix=1;auto name=resources.getUniqueResourceName("/NotePart",suffix);
                resources.getKey("/XObject").replaceKey(name,form);
                page.addPageContents(result.newStream("q\n"+placement.unparse()+" cm\n"+name+" Do\nQ\n"),false);
            }
        }
        require(!result.anyWarnings(),"INVALID");
        require(ftruncate(outputFd,0)==0 && lseek(outputFd,0,SEEK_SET)==0,"IO");
        Output output(outputFd);QPDFWriter writer(result);writer.setOutputPipeline(&output);writer.write();
    } catch(...) { throwJava(env); }
}

// Portable single-background dependency assembled without rasterization or lost page objects.
extern "C" JNIEXPORT void JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_mergeBackgrounds(JNIEnv* env,jobject,jint requestFd,jint outputFd) {
    try {
        Request request(requestFd);require(request.integer()==0x4e544231,"INVALID");
        auto count=request.integer();require(count>0 && count<=500,"LIMIT");
        std::vector<std::unique_ptr<Source>> inputs;
        for(uint32_t i=0;i<count;++i) {
            auto length=request.integer();require(length>0 && length<=MaxInput && length<=request.bytes.size()-request.offset,"LIMIT");
            std::vector<char> bytes(request.bytes.begin()+request.offset,request.bytes.begin()+request.offset+length);request.offset+=length;
            inputs.push_back(std::make_unique<Source>(std::move(bytes)));
        }
        auto pages=request.integer();require(pages>0 && pages<=MaxPages,"LIMIT");
        QPDF result;result.emptyPDF();auto& destination=QPDFPageDocumentHelper::get(result);
        for(uint32_t i=0;i<pages;++i) {
            auto asset=request.integer();auto page=request.integer();
            require(asset<inputs.size() && page<inputs[asset]->pages.size(),"INVALID");
            destination.addPage(inputs[asset]->pages[page],false);
        }
        require(request.offset==request.bytes.size(),"INVALID");
        require(ftruncate(outputFd,0)==0 && lseek(outputFd,0,SEEK_SET)==0,"IO");
        Output output(outputFd);QPDFWriter writer(result);writer.setOutputPipeline(&output);writer.write();
    } catch(...) { throwJava(env); }
}
