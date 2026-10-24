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
#include <qpdf/QPDF.hh>
#include <qpdf/QPDFExc.hh>
#include <qpdf/QPDFPageDocumentHelper.hh>
#include <qpdf/QPDFPageObjectHelper.hh>
#include <qpdf/QPDFWriter.hh>
#include <qpdf/Pipeline.hh>
#include "fpdfview.h"
#include "fpdf_text.h"
#include "fpdf_edit.h"
#include "fpdf_save.h"

namespace {
constexpr size_t MaxInput = 64 * 1024 * 1024;
constexpr size_t MaxRequest = 8 * 1024 * 1024;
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
    explicit Source(int fd) : bytes(readFile(fd, MaxInput)) {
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
        require(!pages.empty() && pages.size() <= MaxPages, "LIMIT");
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
struct Document {
    FPDF_DOCUMENT value;
    explicit Document(const std::vector<char>& b) {
        initialize(); value = FPDF_LoadMemDocument64(b.data(), b.size(), nullptr);
        require(value != nullptr, "INVALID");
    }
    Document() { initialize(); value = FPDF_CreateNewDocument(); require(value, "LIMIT"); }
    ~Document() { FPDF_CloseDocument(value); }
};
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
Java_com_andyvale_notetaking_engine_pdf_PdfNative_text(JNIEnv* env, jobject, jint fd, jint index) {
    try {
        Source src(fd); require(index >= 0 && size_t(index) < src.pages.size(), "INVALID");
        Document doc(src.bytes); Page page(doc.value, index); TextPage text(page.value);
        int count = FPDFText_CountChars(text.value); require(count >= 0 && count <= MaxChars, "LIMIT");
        std::vector<double> result; result.reserve(size_t(count)*5);
        const auto& info = src.metadata[index];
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
Java_com_andyvale_notetaking_engine_pdf_PdfNative_render(JNIEnv* env, jobject, jint fd, jint index, jobject bitmap) {
    try {
        Source src(fd); require(index >= 0 && size_t(index) < src.pages.size(), "INVALID");
        Document doc(src.bytes); Page page(doc.value,index);
        AndroidBitmapInfo info{};
        require(AndroidBitmap_getInfo(env,bitmap,&info) == ANDROID_BITMAP_RESULT_SUCCESS &&
            info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 && info.width <= 2048 && info.height <= 2048, "LIMIT");
        void* pixels = nullptr;
        require(AndroidBitmap_lockPixels(env,bitmap,&pixels) == ANDROID_BITMAP_RESULT_SUCCESS, "IO");
        auto target = FPDFBitmap_CreateEx(int(info.width),int(info.height),FPDFBitmap_BGRA,pixels,int(info.stride));
        if (!target) { AndroidBitmap_unlockPixels(env,bitmap); throw Failure("LIMIT"); }
        FPDFBitmap_FillRect(target,0,0,int(info.width),int(info.height),0xffffffff);
        FPDF_RenderPageBitmap(target,page.value,0,0,int(info.width),int(info.height),0,FPDF_ANNOT|FPDF_REVERSE_BYTE_ORDER);
        FPDFBitmap_Destroy(target);
        AndroidBitmap_unlockPixels(env,bitmap);
    } catch (...) { throwJava(env); }
}
extern "C" JNIEXPORT void JNICALL
Java_com_andyvale_notetaking_engine_pdf_PdfNative_export(JNIEnv* env, jobject, jint fd, jint requestFd, jint outputFd) {
    try {
        Request request(requestFd);
        auto magic=request.integer(); require(magic==0x50444631 || magic==0x50444632,"INVALID");
        auto count=request.integer(); require(count>0 && count<=MaxPages,"LIMIT");
        std::unique_ptr<Source> src;
        if(magic==0x50444631) { src=std::make_unique<Source>(fd); require(count==src->pages.size(),"INVALID"); }
        std::vector<int> sourceIndices;
        Document ink;
        std::vector<bool> hasInk;
        for (size_t index=0; index<count; ++index) {
            int sourceIndex=int(index); int pattern=0; float spacing=24; uint32_t paperColor=0xffd7dee8;
            PageInfo info{};
            if(magic==0x50444632) {
                sourceIndex=static_cast<int32_t>(request.integer());
                info.w=request.real();info.h=request.real();
                require(info.w>0 && info.w<=14400 && info.h>0 && info.h<=14400,"LIMIT");
                pattern=int(request.integer());spacing=request.real();paperColor=request.integer();
                require(pattern>=0 && pattern<=2 && spacing>=1,"INVALID");
                if(sourceIndex>=0 && !src) src=std::make_unique<Source>(fd);
            }
            if(sourceIndex>=0) {
                require(src && size_t(sourceIndex)<src->pages.size(),"INVALID");
                if(magic==0x50444632) require(std::abs(info.w-src->metadata[sourceIndex].w)<0.01 && std::abs(info.h-src->metadata[sourceIndex].h)<0.01,"INVALID");
                info=src->metadata[sourceIndex];
            }
            sourceIndices.push_back(sourceIndex);
            Page page(FPDFPage_New(ink.value,int(index),info.w,info.h));
            if(sourceIndex<0 && pattern>0) {
                auto line=[&](float x1,float y1,float x2,float y2) {
                    auto path=FPDFPageObj_CreateNewPath(x1,y1);require(path,"LIMIT");
                    if(!FPDFPath_LineTo(path,x2,y2) || !FPDFPageObj_SetStrokeColor(path,(paperColor>>16)&255,(paperColor>>8)&255,paperColor&255,(paperColor>>24)&255) ||
                        !FPDFPageObj_SetStrokeWidth(path,0.6f) || !FPDFPath_SetDrawMode(path,0,1)) { FPDFPageObj_Destroy(path); throw Failure("INVALID"); }
                    FPDFPage_InsertObject(page.value,path);
                };
                for(float y=spacing;y<info.h;y+=spacing) line(0,float(info.h)-y,float(info.w),float(info.h)-y);
                if(pattern==2) for(float x=spacing;x<info.w;x+=spacing) line(x,0,x,float(info.h));
            }
            auto shapes = request.integer(); require(shapes <= 10000, "LIMIT"); hasInk.push_back(shapes > 0);
            for (uint32_t shape=0; shape<shapes; ++shape) {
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
                    require(FPDFPath_SetDrawMode(path,FPDF_FILLMODE_ALTERNATE,0), "INVALID");
                    FPDFPage_InsertObject(page.value,path); path=nullptr;
                } catch (...) { if (path) FPDFPageObj_Destroy(path); throw; }
            }
            require(FPDFPage_GenerateContent(page.value), "INVALID");
        }
        require(request.offset == request.bytes.size(), "INVALID");
        MemoryWriter buffer; require(FPDF_SaveAsCopy(ink.value,&buffer,FPDF_NO_INCREMENTAL), "IO");
        QPDF overlay; overlay.setSuppressWarnings(true); overlay.setAttemptRecovery(false);
        overlay.processMemoryFile("private vector overlay",buffer.data.data(),buffer.data.size());
        auto overlayPages = QPDFPageDocumentHelper::get(overlay).getAllPages();
        // QPDF owns page structure/copying. PDFium only constructs vector overlay pages.
        QPDF result; result.emptyPDF();
        auto& dest = QPDFPageDocumentHelper::get(result);
        for(size_t i=0;i<count;++i) {
            if(sourceIndices[i]>=0) dest.addPage(src->pages[sourceIndices[i]],false);
            else dest.addPage(overlayPages[i],false);
        }
        auto pages = dest.getAllPages();
        for (size_t i=0; i<pages.size(); ++i) {
            if (!hasInk[i] || sourceIndices[i]<0) continue;
            auto& page = pages[i];
            auto form = result.copyForeignObject(overlayPages[i].getFormXObjectForPage());
            auto resources = page.getAttribute("/Resources",true);
            int suffix=1; auto name=resources.getUniqueResourceName("/NoteInk",suffix);
            auto content=page.placeFormXObject(form,name,page.getCropBox().getArrayAsRectangle(),true,true,true);
            require(!content.empty(), "INVALID");
            resources.mergeResources(QPDFObjectHandle::parse("<< /XObject << >> >>"));
            resources.getKey("/XObject").replaceKey(name,form);
            auto existing=page.getObjectHandle().getKey("/Annots");
            if(existing.isArray() && existing.getArrayNItems()>0) {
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
