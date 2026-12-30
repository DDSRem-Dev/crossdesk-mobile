#include "features/terminal/terminal_glyph_atlas.h"

#include <fontconfig/fontconfig.h>
#include <ft2build.h>
#include FT_FREETYPE_H

#include <algorithm>
#include <cmath>
#include <cstring>
#include <string>
#include <vector>

namespace crossdesk::terminal_ui {

namespace {

uint32_t DecodeFirstUtf8Codepoint(const std::string& s) {
  if (s.empty()) return 0;
  const uint8_t b0 = static_cast<uint8_t>(s[0]);
  if (b0 < 0x80u) return b0;
  if ((b0 & 0xE0u) == 0xC0u && s.size() >= 2) {
    return ((b0 & 0x1Fu) << 6) | (static_cast<uint8_t>(s[1]) & 0x3Fu);
  }
  if ((b0 & 0xF0u) == 0xE0u && s.size() >= 3) {
    return ((b0 & 0x0Fu) << 12) | ((static_cast<uint8_t>(s[1]) & 0x3Fu) << 6) |
           (static_cast<uint8_t>(s[2]) & 0x3Fu);
  }
  if ((b0 & 0xF8u) == 0xF0u && s.size() >= 4) {
    return ((b0 & 0x07u) << 18) | ((static_cast<uint8_t>(s[1]) & 0x3Fu) << 12) |
           ((static_cast<uint8_t>(s[2]) & 0x3Fu) << 6) |
           (static_cast<uint8_t>(s[3]) & 0x3Fu);
  }
  return 0xFFFDu;
}

struct FontCandidate {
  std::string path;
  int index = 0;
};

FontCandidate MatchFont(FcConfig* fc, const char* family, int weight, int slant) {
  FontCandidate out;
  FcPattern* pat = FcPatternCreate();
  if (!pat) return out;
  FcPatternAddString(pat, FC_FAMILY, reinterpret_cast<const FcChar8*>(family));
  FcPatternAddInteger(pat, FC_WEIGHT, weight);
  FcPatternAddInteger(pat, FC_SLANT, slant);
  FcConfigSubstitute(fc, pat, FcMatchPattern);
  FcDefaultSubstitute(pat);
  FcResult res = FcResultMatch;
  FcPattern* match = FcFontMatch(fc, pat, &res);
  if (match) {
    FcChar8* file = nullptr;
    int idx = 0;
    if (FcPatternGetString(match, FC_FILE, 0, &file) == FcResultMatch && file) {
      out.path = reinterpret_cast<const char*>(file);
      if (FcPatternGetInteger(match, FC_INDEX, 0, &idx) == FcResultMatch) out.index = idx;
    }
    FcPatternDestroy(match);
  }
  FcPatternDestroy(pat);
  return out;
}

FontCandidate MatchFontForCodepoint(FcConfig* fc, uint32_t cp, int weight, int slant) {
  FontCandidate out;
  FcPattern* pat = FcPatternCreate();
  FcCharSet* cs = FcCharSetCreate();
  if (!pat || !cs) {
    if (pat) FcPatternDestroy(pat);
    if (cs) FcCharSetDestroy(cs);
    return out;
  }
  FcCharSetAddChar(cs, cp);
  FcPatternAddString(pat, FC_FAMILY, reinterpret_cast<const FcChar8*>("monospace"));
  FcPatternAddInteger(pat, FC_WEIGHT, weight);
  FcPatternAddInteger(pat, FC_SLANT, slant);
  FcPatternAddCharSet(pat, FC_CHARSET, cs);
  FcConfigSubstitute(fc, pat, FcMatchPattern);
  FcDefaultSubstitute(pat);
  FcResult res = FcResultMatch;
  FcPattern* match = FcFontMatch(fc, pat, &res);
  if (match) {
    FcChar8* file = nullptr;
    int idx = 0;
    if (FcPatternGetString(match, FC_FILE, 0, &file) == FcResultMatch && file) {
      out.path = reinterpret_cast<const char*>(file);
      if (FcPatternGetInteger(match, FC_INDEX, 0, &idx) == FcResultMatch) out.index = idx;
    }
    FcPatternDestroy(match);
  }
  FcCharSetDestroy(cs);
  FcPatternDestroy(pat);
  return out;
}

}  // namespace

struct TerminalGlyphAtlas::PlatformImpl {
  FT_Library ft = nullptr;
  FcConfig* fc = nullptr;
  FT_Face regular = nullptr;
  FT_Face bold = nullptr;
  FT_Face italic = nullptr;
  FT_Face bold_italic = nullptr;
  struct FallbackFace {
    std::string key;
    FT_Face face = nullptr;
  };
  std::vector<FallbackFace> fallbacks;
  int px_size = 14;

  void ReleaseFaces() {
    auto done = [](FT_Face& f) {
      if (f) { FT_Done_Face(f); f = nullptr; }
    };
    done(regular);
    done(bold);
    done(italic);
    done(bold_italic);
    for (auto& fb : fallbacks) done(fb.face);
    fallbacks.clear();
  }

  FT_Face OpenSizedFace(const FontCandidate& cand) {
    if (!ft || cand.path.empty()) return nullptr;
    FT_Face face = nullptr;
    if (FT_New_Face(ft, cand.path.c_str(), cand.index, &face) != 0 || !face) return nullptr;
    if (FT_Set_Pixel_Sizes(face, 0, static_cast<FT_UInt>(px_size)) != 0) {
      // Bitmap-only fallback (e.g. color emoji strike): pick nearest strike if available.
      if (face->num_fixed_sizes > 0) {
        FT_Select_Size(face, 0);
      } else {
        FT_Done_Face(face);
        return nullptr;
      }
    }
    return face;
  }

  FT_Face FindOrOpenFallback(uint32_t cp, bool is_bold, bool is_italic) {
    for (auto& fb : fallbacks) {
      if (fb.face && FT_Get_Char_Index(fb.face, cp) != 0) return fb.face;
    }
    if (!fc) return nullptr;
    const auto cand = MatchFontForCodepoint(
        fc, cp, is_bold ? FC_WEIGHT_BOLD : FC_WEIGHT_REGULAR,
        is_italic ? FC_SLANT_ITALIC : FC_SLANT_ROMAN);
    if (cand.path.empty()) return nullptr;
    const std::string key = cand.path + "#" + std::to_string(cand.index);
    for (auto& fb : fallbacks) {
      if (fb.key == key) return fb.face;
    }
    FT_Face face = OpenSizedFace(cand);
    if (!face) return nullptr;
    if (fallbacks.size() >= 12) {
      if (fallbacks.front().face) FT_Done_Face(fallbacks.front().face);
      fallbacks.erase(fallbacks.begin());
    }
    fallbacks.push_back({key, face});
    return face;
  }

  ~PlatformImpl() {
    ReleaseFaces();
    if (fc) FcConfigDestroy(fc);
    if (ft) FT_Done_FreeType(ft);
  }
};

TerminalGlyphAtlas::TerminalGlyphAtlas() : impl_(std::make_unique<PlatformImpl>()) {
  FT_Init_FreeType(&impl_->ft);
  impl_->fc = FcInitLoadConfigAndFonts();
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
  if (!impl_->ft || !impl_->fc) return false;
  impl_->ReleaseFaces();
  impl_->px_size = std::max(8, static_cast<int>(std::round(font_size_px * scale_factor)));

  const auto reg_cand = MatchFont(impl_->fc, "monospace", FC_WEIGHT_REGULAR, FC_SLANT_ROMAN);
  impl_->regular = impl_->OpenSizedFace(reg_cand);
  if (!impl_->regular) return false;

  impl_->bold = impl_->OpenSizedFace(
      MatchFont(impl_->fc, "monospace", FC_WEIGHT_BOLD, FC_SLANT_ROMAN));
  impl_->italic = impl_->OpenSizedFace(
      MatchFont(impl_->fc, "monospace", FC_WEIGHT_REGULAR, FC_SLANT_ITALIC));
  impl_->bold_italic = impl_->OpenSizedFace(
      MatchFont(impl_->fc, "monospace", FC_WEIGHT_BOLD, FC_SLANT_ITALIC));

  int cell_w = static_cast<int>(std::round(impl_->px_size * 0.6));
  const FT_UInt m_gid = FT_Get_Char_Index(impl_->regular, 'M');
  if (m_gid != 0 && FT_Load_Glyph(impl_->regular, m_gid, FT_LOAD_DEFAULT) == 0) {
    cell_w = static_cast<int>(std::round(static_cast<double>(impl_->regular->glyph->advance.x) / 64.0));
  }
  const double ascent =
      std::ceil(static_cast<double>(impl_->regular->size->metrics.ascender) / 64.0);
  const double descent =
      std::ceil(std::abs(static_cast<double>(impl_->regular->size->metrics.descender)) / 64.0);
  const double pad_v = std::round(2.5 * static_cast<double>(scale_factor));

  out_metrics.cell_w = std::max(4, cell_w);
  out_metrics.cell_h = std::max(8, static_cast<int>(std::ceil(ascent + descent + pad_v)));
  out_metrics.baseline_y =
      std::clamp(static_cast<int>(std::ceil(ascent + std::round(1.0 * scale_factor))),
                 1, out_metrics.cell_h - 1);
  return true;
}

bool TerminalGlyphAtlas::RasterizePlatform(const std::string& utf8, bool bold, bool italic,
                                           uint8_t cell_width, RasterizedGlyph& out_glyph) {
  if (!impl_->regular || utf8.empty()) return false;
  const uint32_t cp = DecodeFirstUtf8Codepoint(utf8);
  if (cp == 0) return false;

  FT_Face face = impl_->regular;
  if (bold && italic && impl_->bold_italic) face = impl_->bold_italic;
  else if (bold && impl_->bold) face = impl_->bold;
  else if (italic && impl_->italic) face = impl_->italic;

  FT_UInt gid = FT_Get_Char_Index(face, cp);
  if (gid == 0 && face != impl_->regular) {
    face = impl_->regular;
    gid = FT_Get_Char_Index(face, cp);
  }
  if (gid == 0) {
    FT_Face fb = impl_->FindOrOpenFallback(cp, bold, italic);
    if (fb) {
      face = fb;
      gid = FT_Get_Char_Index(face, cp);
    }
  }
  if (gid == 0) return false;

  if (FT_Load_Glyph(face, gid, FT_LOAD_DEFAULT | FT_LOAD_TARGET_NORMAL) != 0) return false;
  if (FT_Render_Glyph(face->glyph, FT_RENDER_MODE_NORMAL) != 0) return false;

  const FT_Bitmap& bmp = face->glyph->bitmap;
  const int w = static_cast<int>(bmp.width);
  const int h = static_cast<int>(bmp.rows);
  if (w <= 0 || h <= 0 || !bmp.buffer) return false;

  out_glyph.width = w;
  out_glyph.height = h;
  out_glyph.is_color = false;
  out_glyph.pixels.resize(static_cast<std::size_t>(w) * static_cast<std::size_t>(h));
  for (int row = 0; row < h; ++row) {
    const uint8_t* src_row = bmp.buffer + row * std::abs(bmp.pitch);
    std::memcpy(out_glyph.pixels.data() + static_cast<std::size_t>(row) * static_cast<std::size_t>(w),
                src_row, static_cast<std::size_t>(w));
  }

  const int cols = std::max<int>(1, cell_width);
  int center_shift = 0;
  if (cols >= 2) {
    const int target_w = metrics_.cell_w * cols;
    const double adv = static_cast<double>(face->glyph->advance.x) / 64.0;
    if (adv > 0.0 && adv < static_cast<double>(target_w)) {
      center_shift = static_cast<int>(std::floor((static_cast<double>(target_w) - adv) * 0.5));
    }
  }
  out_glyph.bearing_x = face->glyph->bitmap_left + center_shift;
  out_glyph.bearing_y = face->glyph->bitmap_top;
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
