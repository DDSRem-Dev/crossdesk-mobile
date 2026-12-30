#include "features/terminal/terminal_glyph_atlas.h"

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <dwrite_2.h>
#include <wrl/client.h>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <string>
#include <vector>

namespace crossdesk::terminal_ui {

using Microsoft::WRL::ComPtr;

namespace {

class SimpleTextSource final : public IDWriteTextAnalysisSource {
 public:
  SimpleTextSource(const wchar_t* text, UINT32 length)
      : text_(text), length_(length) {}

  HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppv) override {
    if (!ppv) return E_POINTER;
    if (riid == __uuidof(IUnknown) || riid == __uuidof(IDWriteTextAnalysisSource)) {
      *ppv = this;
      AddRef();
      return S_OK;
    }
    *ppv = nullptr;
    return E_NOINTERFACE;
  }
  ULONG STDMETHODCALLTYPE AddRef() override { return 1; }
  ULONG STDMETHODCALLTYPE Release() override { return 1; }

  HRESULT STDMETHODCALLTYPE GetTextAtPosition(UINT32 pos, const WCHAR** text_str,
                                              UINT32* text_len) override {
    if (pos >= length_) {
      *text_str = nullptr;
      *text_len = 0;
      return S_OK;
    }
    *text_str = text_ + pos;
    *text_len = length_ - pos;
    return S_OK;
  }

  HRESULT STDMETHODCALLTYPE GetTextBeforePosition(UINT32 pos, const WCHAR** text_str,
                                                  UINT32* text_len) override {
    if (pos == 0 || pos > length_) {
      *text_str = nullptr;
      *text_len = 0;
      return S_OK;
    }
    *text_str = text_;
    *text_len = pos;
    return S_OK;
  }

  DWRITE_READING_DIRECTION STDMETHODCALLTYPE GetParagraphReadingDirection() override {
    return DWRITE_READING_DIRECTION_LEFT_TO_RIGHT;
  }

  HRESULT STDMETHODCALLTYPE GetLocaleName(UINT32 pos, UINT32* text_len,
                                          const WCHAR** locale_name) override {
    *text_len = (pos < length_) ? (length_ - pos) : 0;
    *locale_name = L"zh-CN";
    return S_OK;
  }

  HRESULT STDMETHODCALLTYPE GetNumberSubstitution(
      UINT32 pos, UINT32* text_len, IDWriteNumberSubstitution** number_sub) override {
    *text_len = (pos < length_) ? (length_ - pos) : 0;
    *number_sub = nullptr;
    return S_OK;
  }

 private:
  const wchar_t* text_;
  UINT32 length_;
};

std::wstring Utf8ToWideStr(const std::string& utf8) {
  if (utf8.empty()) return {};
  const int needed = MultiByteToWideChar(
      CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()), nullptr, 0);
  if (needed <= 0) return {};
  std::wstring out(static_cast<std::size_t>(needed), L'\0');
  MultiByteToWideChar(CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()),
                      out.data(), needed);
  return out;
}

uint32_t DecodeFirstCodepoint(const std::wstring& ws) {
  if (ws.empty()) return 0;
  const uint32_t c0 = static_cast<uint32_t>(ws[0]);
  if (c0 >= 0xD800u && c0 <= 0xDBFFu && ws.size() >= 2) {
    const uint32_t c1 = static_cast<uint32_t>(ws[1]);
    if (c1 >= 0xDC00u && c1 <= 0xDFFFu) {
      return 0x10000u + (((c0 - 0xD800u) << 10) | (c1 - 0xDC00u));
    }
  }
  return c0;
}

ComPtr<IDWriteFontFace> FindFamilyFace(IDWriteFontCollection* collection,
                                       const wchar_t* family_name,
                                       DWRITE_FONT_WEIGHT weight,
                                       DWRITE_FONT_STYLE style) {
  if (!collection || !family_name) return nullptr;
  UINT32 idx = 0;
  BOOL exists = FALSE;
  if (FAILED(collection->FindFamilyName(family_name, &idx, &exists)) || !exists) {
    return nullptr;
  }
  ComPtr<IDWriteFontFamily> family;
  if (FAILED(collection->GetFontFamily(idx, &family)) || !family) return nullptr;
  ComPtr<IDWriteFont> font;
  if (FAILED(family->GetFirstMatchingFont(weight, DWRITE_FONT_STRETCH_NORMAL, style, &font)) ||
      !font) {
    return nullptr;
  }
  ComPtr<IDWriteFontFace> face;
  if (FAILED(font->CreateFontFace(&face))) return nullptr;
  return face;
}

}  // namespace

struct TerminalGlyphAtlas::PlatformImpl {
  ComPtr<IDWriteFactory> factory;
  ComPtr<IDWriteFactory2> factory2;
  ComPtr<IDWriteFontCollection> sys_fonts;
  ComPtr<IDWriteFontFallback> fallback;

  std::wstring base_family;
  ComPtr<IDWriteFontFace> regular;
  ComPtr<IDWriteFontFace> bold;
  ComPtr<IDWriteFontFace> italic;
  ComPtr<IDWriteFontFace> bold_italic;
  float em_size_px = 14.0f;
};

TerminalGlyphAtlas::TerminalGlyphAtlas() : impl_(std::make_unique<PlatformImpl>()) {
  if (SUCCEEDED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory2),
                                    reinterpret_cast<IUnknown**>(impl_->factory2.GetAddressOf()))) &&
      impl_->factory2) {
    impl_->factory = impl_->factory2;
    impl_->factory2->GetSystemFontFallback(&impl_->fallback);
  } else {
    DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory),
                        reinterpret_cast<IUnknown**>(impl_->factory.GetAddressOf()));
  }
  if (impl_->factory) {
    impl_->factory->GetSystemFontCollection(&impl_->sys_fonts);
  }
}

TerminalGlyphAtlas::~TerminalGlyphAtlas() = default;

bool TerminalGlyphAtlas::Configure(int font_size_px, float scale_factor) {
  font_size_px = std::clamp(font_size_px, 9, 32);
  scale_factor = std::clamp(scale_factor, 0.75f, 4.0f);
  if (font_size_px == font_size_px_ && std::fabs(scale_factor - scale_factor_) < 0.01f &&
      impl_->regular != nullptr) {
    return false;
  }
  font_size_px_ = font_size_px;
  scale_factor_ = scale_factor;
  lru_list_.clear();
  lru_map_.clear();
  return ConfigurePlatform(font_size_px_, scale_factor_, metrics_);
}

bool TerminalGlyphAtlas::ConfigurePlatform(int font_size_px, float scale_factor,
                                           TerminalCellMetrics& out_metrics) {
  if (!impl_->factory || !impl_->sys_fonts) return false;
  impl_->em_size_px = static_cast<float>(font_size_px) * scale_factor;

  static const wchar_t* kPreferred[] = {
      L"Cascadia Mono",
      L"Cascadia Code",
      L"Consolas",
      L"Courier New",
  };
  impl_->regular.Reset();
  impl_->base_family.clear();
  for (const wchar_t* fam : kPreferred) {
    impl_->regular = FindFamilyFace(impl_->sys_fonts.Get(), fam, DWRITE_FONT_WEIGHT_NORMAL,
                                    DWRITE_FONT_STYLE_NORMAL);
    if (impl_->regular) {
      impl_->base_family = fam;
      break;
    }
  }
  if (!impl_->regular) return false;

  impl_->bold = FindFamilyFace(impl_->sys_fonts.Get(), impl_->base_family.c_str(),
                               DWRITE_FONT_WEIGHT_BOLD, DWRITE_FONT_STYLE_NORMAL);
  impl_->italic = FindFamilyFace(impl_->sys_fonts.Get(), impl_->base_family.c_str(),
                                 DWRITE_FONT_WEIGHT_NORMAL, DWRITE_FONT_STYLE_ITALIC);
  impl_->bold_italic = FindFamilyFace(impl_->sys_fonts.Get(), impl_->base_family.c_str(),
                                      DWRITE_FONT_WEIGHT_BOLD, DWRITE_FONT_STYLE_ITALIC);
  if (!impl_->bold) impl_->bold = impl_->regular;
  if (!impl_->italic) impl_->italic = impl_->regular;
  if (!impl_->bold_italic) impl_->bold_italic = impl_->bold;

  DWRITE_FONT_METRICS fm{};
  impl_->regular->GetMetrics(&fm);
  const float design_scale =
      fm.designUnitsPerEm > 0 ? (impl_->em_size_px / static_cast<float>(fm.designUnitsPerEm)) : 1.0f;

  UINT32 m_cp = static_cast<UINT32>('M');
  UINT16 m_gid = 0;
  float m_adv_px = impl_->em_size_px * 0.6f;
  if (SUCCEEDED(impl_->regular->GetGlyphIndices(&m_cp, 1, &m_gid)) && m_gid != 0) {
    DWRITE_GLYPH_METRICS gm{};
    if (SUCCEEDED(impl_->regular->GetDesignGlyphMetrics(&m_gid, 1, &gm, FALSE))) {
      m_adv_px = static_cast<float>(gm.advanceWidth) * design_scale;
    }
  }

  const float ascent = std::ceil(static_cast<float>(fm.ascent) * design_scale);
  const float descent = std::ceil(static_cast<float>(fm.descent) * design_scale);
  const float line_gap = std::ceil(std::max(0.0f, static_cast<float>(fm.lineGap) * design_scale));
  const float pad_v = std::round(2.5f * scale_factor);

  out_metrics.cell_w = std::max(4, static_cast<int>(std::round(m_adv_px)));
  out_metrics.cell_h =
      std::max(8, static_cast<int>(std::ceil(ascent + descent + line_gap + pad_v)));
  out_metrics.baseline_y =
      std::clamp(static_cast<int>(std::ceil(ascent + std::round(1.0f * scale_factor))),
                 1, out_metrics.cell_h - 1);
  return true;
}

bool TerminalGlyphAtlas::RasterizePlatform(const std::string& utf8, bool bold, bool italic,
                                           uint8_t cell_width, RasterizedGlyph& out_glyph) {
  if (!impl_->factory || !impl_->regular || utf8.empty()) return false;
  const std::wstring ws = Utf8ToWideStr(utf8);
  if (ws.empty()) return false;
  const UINT32 cp = static_cast<UINT32>(DecodeFirstCodepoint(ws));
  if (cp == 0) return false;

  ComPtr<IDWriteFontFace> face = impl_->regular;
  if (bold && italic && impl_->bold_italic) face = impl_->bold_italic;
  else if (bold && impl_->bold) face = impl_->bold;
  else if (italic && impl_->italic) face = impl_->italic;

  UINT16 gid = 0;
  float draw_em = impl_->em_size_px;
  if (FAILED(face->GetGlyphIndices(&cp, 1, &gid)) || gid == 0) {
    // Resolve CJK / symbol / Emoji font via Windows system font fallback.
    if (impl_->fallback && impl_->sys_fonts) {
      SimpleTextSource src(ws.c_str(), static_cast<UINT32>(ws.size()));
      UINT32 mapped_len = 0;
      ComPtr<IDWriteFont> mapped_font;
      FLOAT mapped_scale = 1.0f;
      if (SUCCEEDED(impl_->fallback->MapCharacters(
              &src, 0, static_cast<UINT32>(ws.size()), impl_->sys_fonts.Get(),
              impl_->base_family.c_str(),
              bold ? DWRITE_FONT_WEIGHT_BOLD : DWRITE_FONT_WEIGHT_NORMAL,
              italic ? DWRITE_FONT_STYLE_ITALIC : DWRITE_FONT_STYLE_NORMAL,
              DWRITE_FONT_STRETCH_NORMAL, &mapped_len, &mapped_font, &mapped_scale)) &&
          mapped_font) {
        ComPtr<IDWriteFontFace> fb_face;
        if (SUCCEEDED(mapped_font->CreateFontFace(&fb_face)) && fb_face) {
          UINT16 fb_gid = 0;
          if (SUCCEEDED(fb_face->GetGlyphIndices(&cp, 1, &fb_gid)) && fb_gid != 0) {
            face = fb_face;
            gid = fb_gid;
            draw_em = impl_->em_size_px * (mapped_scale > 0.1f ? mapped_scale : 1.0f);
          }
        }
      }
    }
  }
  if (gid == 0) return false;

  DWRITE_FONT_METRICS fm{};
  face->GetMetrics(&fm);
  const float design_scale =
      fm.designUnitsPerEm > 0 ? (draw_em / static_cast<float>(fm.designUnitsPerEm)) : 1.0f;
  float advance_px = static_cast<float>(metrics_.cell_w * std::max<int>(1, cell_width));
  DWRITE_GLYPH_METRICS gm{};
  if (SUCCEEDED(face->GetDesignGlyphMetrics(&gid, 1, &gm, FALSE))) {
    advance_px = static_cast<float>(gm.advanceWidth) * design_scale;
  }

  DWRITE_GLYPH_RUN run{};
  run.fontFace = face.Get();
  run.fontEmSize = draw_em;
  run.glyphCount = 1;
  run.glyphIndices = &gid;
  run.glyphAdvances = &advance_px;
  DWRITE_GLYPH_OFFSET goff{0.0f, 0.0f};
  run.glyphOffsets = &goff;
  run.isSideways = FALSE;
  run.bidiLevel = 0;

  ComPtr<IDWriteGlyphRunAnalysis> analysis;
  HRESULT hr = impl_->factory->CreateGlyphRunAnalysis(
      &run, 1.0f, nullptr, DWRITE_RENDERING_MODE_CLEARTYPE_NATURAL_SYMMETRIC,
      DWRITE_MEASURING_MODE_NATURAL, 0.0f, 0.0f, &analysis);
  if (FAILED(hr) || !analysis) return false;

  RECT bounds{};
  hr = analysis->GetAlphaTextureBounds(DWRITE_TEXTURE_CLEARTYPE_3x1, &bounds);
  if (FAILED(hr)) return false;

  const int w = static_cast<int>(bounds.right - bounds.left);
  const int h = static_cast<int>(bounds.bottom - bounds.top);
  if (w <= 0 || h <= 0 || w > 512 || h > 512) return false;

  const UINT32 buf_size = static_cast<UINT32>(w) * static_cast<UINT32>(h) * 3u;
  std::vector<BYTE> rgb_alpha(buf_size, 0);
  hr = analysis->CreateAlphaTexture(DWRITE_TEXTURE_CLEARTYPE_3x1, &bounds,
                                    rgb_alpha.data(), buf_size);
  if (FAILED(hr)) return false;

  out_glyph.width = w;
  out_glyph.height = h;
  out_glyph.is_color = false;
  out_glyph.pixels.resize(static_cast<std::size_t>(w) * static_cast<std::size_t>(h));
  for (std::size_t i = 0; i < out_glyph.pixels.size(); ++i) {
    const unsigned r = rgb_alpha[i * 3u + 0u];
    const unsigned g = rgb_alpha[i * 3u + 1u];
    const unsigned b = rgb_alpha[i * 3u + 2u];
    out_glyph.pixels[i] = static_cast<uint8_t>((r + g + b + 1u) / 3u);
  }

  const int cols = std::max<int>(1, cell_width);
  int center_shift = 0;
  if (cols >= 2) {
    const int target_w = metrics_.cell_w * cols;
    if (advance_px > 0.0f && advance_px < static_cast<float>(target_w)) {
      center_shift = static_cast<int>(std::floor((static_cast<float>(target_w) - advance_px) * 0.5f));
    }
  }
  out_glyph.bearing_x = static_cast<int>(bounds.left) + center_shift;
  out_glyph.bearing_y = -static_cast<int>(bounds.top);
  return true;
}

const RasterizedGlyph* TerminalGlyphAtlas::GetGlyph(const std::string& utf8, bool bold, bool italic,
                                                    uint8_t cell_width) {
  if (utf8.empty() || utf8 == " ") return nullptr;
  CacheKey key;
  key.utf8 = utf8;
  key.flags = static_cast<uint8_t>((bold ? 1u : 0u) | (italic ? 2u : 0u) |
                                   (cell_width >= 2 ? 4u : 0u));

  auto it = lru_map_.find(key);
  if (it != lru_map_.end()) {
    lru_list_.splice(lru_list_.begin(), lru_list_, it->second);
    return &it->second->second;
  }

  RasterizedGlyph glyph;
  if (!RasterizePlatform(utf8, bold, italic, cell_width, glyph)) {
    return nullptr;
  }

  if (lru_list_.size() >= kMaxCachedGlyphs) {
    lru_map_.erase(lru_list_.back().first);
    lru_list_.pop_back();
  }
  lru_list_.emplace_front(std::move(key), std::move(glyph));
  lru_map_[lru_list_.front().first] = lru_list_.begin();
  return &lru_list_.front().second;
}

}  // namespace crossdesk::terminal_ui
