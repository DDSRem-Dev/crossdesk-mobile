#ifndef CROSSDESK_DESKTOP_TERMINAL_GLYPH_ATLAS_H_
#define CROSSDESK_DESKTOP_TERMINAL_GLYPH_ATLAS_H_

#include <cstdint>
#include <list>
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>

namespace crossdesk::terminal_ui {

struct TerminalCellMetrics {
  int cell_w = 16;      // Physical pixel width of one 1-column monospace cell
  int cell_h = 32;      // Physical pixel height of one terminal row
  int baseline_y = 24;  // Physical pixels from cell top to text baseline
};

struct RasterizedGlyph {
  int width = 0;        // Bitmap width in physical pixels
  int height = 0;       // Bitmap height in physical pixels
  int bearing_x = 0;    // Offset in pixels from cell left to bitmap left
  int bearing_y = 0;    // Offset in pixels from baseline UP to bitmap top
  bool is_color = false;
  // !is_color -> width * height single-channel alpha [0..255]
  //  is_color -> width * height * 4 premultiplied RGBA8 bytes (e.g. color Emoji)
  std::vector<uint8_t> pixels;
};

// Cross-platform zero-third-party-dep native monospace glyph rasterizer & LRU cache:
// - macOS:   CoreText + CoreGraphics
// - Windows: DirectWrite (IDWriteFactory2 + IDWriteFontFallback + IDWriteGlyphRunAnalysis)
// - Linux:   FreeType2 + Fontconfig
class TerminalGlyphAtlas {
 public:
  TerminalGlyphAtlas();
  ~TerminalGlyphAtlas();

  TerminalGlyphAtlas(const TerminalGlyphAtlas&) = delete;
  TerminalGlyphAtlas& operator=(const TerminalGlyphAtlas&) = delete;

  // Reconfigures font rasterizer when logical font size or display scale factor changes.
  // Returns true if font configuration or metrics changed.
  bool Configure(int font_size_px, float scale_factor);

  TerminalCellMetrics Metrics() const { return metrics_; }
  int FontSizePx() const { return font_size_px_; }
  float ScaleFactor() const { return scale_factor_; }

  // Returns cached or freshly rasterized glyph for a single cell (UTF-8 cluster, width 1 or 2).
  // Returns nullptr for blank/space cells.
  const RasterizedGlyph* GetGlyph(const std::string& utf8, bool bold, bool italic,
                                  uint8_t cell_width);

 private:
  struct CacheKey {
    std::string utf8;
    uint8_t flags = 0;  // bit 0 = bold, bit 1 = italic, bit 2 = wide (width >= 2)
    bool operator==(const CacheKey& o) const {
      return flags == o.flags && utf8 == o.utf8;
    }
  };

  struct CacheKeyHash {
    std::size_t operator()(const CacheKey& k) const noexcept {
      return std::hash<std::string>{}(k.utf8) ^
             (static_cast<std::size_t>(k.flags) * 0x9e3779b9u);
    }
  };

  struct PlatformImpl;
  static constexpr std::size_t kMaxCachedGlyphs = 4096;

  bool ConfigurePlatform(int font_size_px, float scale_factor, TerminalCellMetrics& out_metrics);
  bool RasterizePlatform(const std::string& utf8, bool bold, bool italic, uint8_t cell_width,
                         RasterizedGlyph& out_glyph);

  std::unique_ptr<PlatformImpl> impl_;
  TerminalCellMetrics metrics_;
  int font_size_px_ = 0;
  float scale_factor_ = 1.0f;

  using LruEntry = std::pair<CacheKey, RasterizedGlyph>;
  std::list<LruEntry> lru_list_;
  std::unordered_map<CacheKey, std::list<LruEntry>::iterator, CacheKeyHash> lru_map_;
};

}  // namespace crossdesk::terminal_ui

#endif  // CROSSDESK_DESKTOP_TERMINAL_GLYPH_ATLAS_H_
