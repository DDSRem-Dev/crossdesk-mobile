#include "features/terminal/terminal_glyph_atlas.h"

#include <CoreFoundation/CoreFoundation.h>
#include <CoreGraphics/CoreGraphics.h>
#include <CoreText/CoreText.h>

#include <algorithm>
#include <cmath>
#include <cstring>

namespace crossdesk::terminal_ui {

struct TerminalGlyphAtlas::PlatformImpl {
  CTFontRef regular = nullptr;
  CTFontRef bold = nullptr;
  CTFontRef italic = nullptr;
  CTFontRef bold_italic = nullptr;
  CGColorSpaceRef gray_cs = nullptr;
  CGColorSpaceRef rgb_cs = nullptr;
  CGColorRef white_gray_color = nullptr;

  void ReleaseFonts() {
    if (regular) { CFRelease(regular); regular = nullptr; }
    if (bold) { CFRelease(bold); bold = nullptr; }
    if (italic) { CFRelease(italic); italic = nullptr; }
    if (bold_italic) { CFRelease(bold_italic); bold_italic = nullptr; }
  }

  ~PlatformImpl() {
    ReleaseFonts();
    if (white_gray_color) CFRelease(white_gray_color);
    if (gray_cs) CFRelease(gray_cs);
    if (rgb_cs) CFRelease(rgb_cs);
  }
};

namespace {

CTFontRef CreateMonospaceFont(CGFloat px_size) {
  static const CFStringRef kPreferred[] = {
      CFSTR("SFMono-Regular"),
      CFSTR("Menlo-Regular"),
      CFSTR("JetBrainsMono-Regular"),
      CFSTR("Monaco"),
  };
  for (CFStringRef name : kPreferred) {
    CTFontRef font = CTFontCreateWithName(name, px_size, nullptr);
    if (font) {
      CFStringRef actual = CTFontCopyPostScriptName(font);
      const bool matched = actual && CFStringCompare(actual, name, 0) == kCFCompareEqualTo;
      if (actual) CFRelease(actual);
      if (matched) return font;
      CFRelease(font);
    }
  }
  return CTFontCreateUIFontForLanguage(kCTFontUIFontUserFixedPitch, px_size, nullptr);
}

CTFontRef CreateVariant(CTFontRef base, CTFontSymbolicTraits traits, CGFloat px_size) {
  if (!base) return nullptr;
  CTFontRef copy = CTFontCreateCopyWithSymbolicTraits(base, px_size, nullptr, traits, traits);
  if (copy) return copy;
  CFRetain(base);
  return base;
}

}  // namespace

TerminalGlyphAtlas::TerminalGlyphAtlas() : impl_(std::make_unique<PlatformImpl>()) {
  impl_->gray_cs = CGColorSpaceCreateDeviceGray();
  impl_->rgb_cs = CGColorSpaceCreateDeviceRGB();
  const CGFloat white_comps[2] = {1.0, 1.0};
  impl_->white_gray_color = CGColorCreate(impl_->gray_cs, white_comps);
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
  impl_->ReleaseFonts();
  const CGFloat px_size = static_cast<CGFloat>(font_size_px) * static_cast<CGFloat>(scale_factor);
  impl_->regular = CreateMonospaceFont(px_size);
  if (!impl_->regular) return false;
  impl_->bold = CreateVariant(impl_->regular, kCTFontTraitBold, px_size);
  impl_->italic = CreateVariant(impl_->regular, kCTFontTraitItalic, px_size);
  impl_->bold_italic =
      CreateVariant(impl_->regular, kCTFontTraitBold | kCTFontTraitItalic, px_size);

  UniChar sample = 'M';
  CGGlyph glyph = 0;
  CGSize advance{px_size * 0.6, 0.0};
  if (CTFontGetGlyphsForCharacters(impl_->regular, &sample, &glyph, 1)) {
    CTFontGetAdvancesForGlyphs(impl_->regular, kCTFontOrientationHorizontal, &glyph, &advance, 1);
  }
  const double ascent = std::ceil(CTFontGetAscent(impl_->regular));
  const double descent = std::ceil(CTFontGetDescent(impl_->regular));
  const double leading = std::ceil(std::max(0.0, CTFontGetLeading(impl_->regular)));
  const double pad_v = std::round(2.5 * static_cast<double>(scale_factor));

  out_metrics.cell_w = std::max(4, static_cast<int>(std::round(advance.width)));
  out_metrics.cell_h =
      std::max(8, static_cast<int>(std::ceil(ascent + descent + leading + pad_v)));
  out_metrics.baseline_y =
      std::clamp(static_cast<int>(std::ceil(ascent + std::round(1.0 * scale_factor))),
                 1, out_metrics.cell_h - 1);
  return true;
}

bool TerminalGlyphAtlas::RasterizePlatform(const std::string& utf8, bool bold, bool italic,
                                           uint8_t cell_width, RasterizedGlyph& out_glyph) {
  if (!impl_->regular || utf8.empty()) return false;
  CFStringRef cfstr = CFStringCreateWithBytes(
      kCFAllocatorDefault, reinterpret_cast<const UInt8*>(utf8.data()),
      static_cast<CFIndex>(utf8.size()), kCFStringEncodingUTF8, false);
  if (!cfstr) return false;
  const CFIndex cf_len = CFStringGetLength(cfstr);
  if (cf_len <= 0) {
    CFRelease(cfstr);
    return false;
  }

  CTFontRef styled = impl_->regular;
  if (bold && italic && impl_->bold_italic) styled = impl_->bold_italic;
  else if (bold && impl_->bold) styled = impl_->bold;
  else if (italic && impl_->italic) styled = impl_->italic;

  CTFontRef resolved = CTFontCreateForString(styled, cfstr, CFRangeMake(0, cf_len));
  CTFontRef draw_font = resolved ? resolved : styled;

  const CTFontSymbolicTraits traits = CTFontGetSymbolicTraits(draw_font);
  const bool is_color = (traits & kCTFontTraitColorGlyphs) != 0;

  const int cols = std::max<int>(1, cell_width);
  const int target_w = metrics_.cell_w * cols;
  const int pad_x = std::max(2, static_cast<int>(std::ceil(2.0f * scale_factor_)));
  const int bmp_w = target_w + pad_x * 2;
  const int bmp_h = metrics_.cell_h;

  // Build CTLine so CoreText handles CJK fallback, surrogate pairs, combining marks, & Emoji.
  CFMutableDictionaryRef attrs = CFDictionaryCreateMutable(
      kCFAllocatorDefault, 2, &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
  CFDictionarySetValue(attrs, kCTFontAttributeName, draw_font);
  if (!is_color && impl_->white_gray_color) {
    CFDictionarySetValue(attrs, kCTForegroundColorAttributeName, impl_->white_gray_color);
  }
  CFAttributedStringRef astr = CFAttributedStringCreate(kCFAllocatorDefault, cfstr, attrs);
  CTLineRef line = astr ? CTLineCreateWithAttributedString(astr) : nullptr;

  double line_w = 0.0;
  if (line) {
    line_w = CTLineGetTypographicBounds(line, nullptr, nullptr, nullptr);
  }

  // Center wide (CJK/Emoji) glyphs cleanly in their 2-cell slot; keep 1-cell monospace left-aligned.
  double draw_x = static_cast<double>(pad_x);
  if (cols >= 2 && line_w > 0.0 && line_w < static_cast<double>(target_w)) {
    draw_x += std::floor((static_cast<double>(target_w) - line_w) * 0.5);
  }
  const double baseline_from_bottom = static_cast<double>(bmp_h - metrics_.baseline_y);

  out_glyph.width = bmp_w;
  out_glyph.height = bmp_h;
  out_glyph.bearing_x = -pad_x;
  out_glyph.bearing_y = metrics_.baseline_y;
  out_glyph.is_color = is_color;

  bool ok = false;
  if (line) {
    if (is_color) {
      out_glyph.pixels.assign(static_cast<std::size_t>(bmp_w) * static_cast<std::size_t>(bmp_h) * 4u, 0);
      CGContextRef ctx = CGBitmapContextCreate(
          out_glyph.pixels.data(), static_cast<std::size_t>(bmp_w), static_cast<std::size_t>(bmp_h),
          8, static_cast<std::size_t>(bmp_w) * 4u, impl_->rgb_cs,
          static_cast<uint32_t>(kCGImageAlphaPremultipliedLast) |
              static_cast<uint32_t>(kCGBitmapByteOrder32Big));
      if (ctx) {
        CGContextSetShouldAntialias(ctx, true);
        CGContextSetAllowsFontSmoothing(ctx, false);
        CGContextSetTextPosition(ctx, draw_x, baseline_from_bottom);
        CTLineDraw(line, ctx);
        CGContextRelease(ctx);
        ok = true;
      }
    } else {
      out_glyph.pixels.assign(static_cast<std::size_t>(bmp_w) * static_cast<std::size_t>(bmp_h), 0);
      CGContextRef ctx = CGBitmapContextCreate(
          out_glyph.pixels.data(), static_cast<std::size_t>(bmp_w), static_cast<std::size_t>(bmp_h),
          8, static_cast<std::size_t>(bmp_w), impl_->gray_cs, kCGImageAlphaNone);
      if (ctx) {
        CGContextSetShouldAntialias(ctx, true);
        CGContextSetAllowsFontSmoothing(ctx, false);
        CGContextSetShouldSmoothFonts(ctx, false);
        CGContextSetShouldSubpixelPositionFonts(ctx, true);
        CGContextSetTextPosition(ctx, draw_x, baseline_from_bottom);
        CTLineDraw(line, ctx);
        CGContextRelease(ctx);
        ok = true;
      }
    }
  }

  if (line) CFRelease(line);
  if (astr) CFRelease(astr);
  if (attrs) CFRelease(attrs);
  if (resolved) CFRelease(resolved);
  CFRelease(cfstr);
  return ok;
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
