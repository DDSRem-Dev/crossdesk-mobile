/*
 * Pure C++ ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level M, Versions 1-12).
 * Zero external dependencies; renders sharp RGBA pixel buffers for Slint UI.
 */

#ifndef CROSSDESK_GUI_FEATURES_SHARE_QR_CODE_H_
#define CROSSDESK_GUI_FEATURES_SHARE_QR_CODE_H_

#include <algorithm>
#include <array>
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <optional>
#include <string_view>
#include <vector>

namespace crossdesk::share {

struct QrMatrix {
  int size = 0;
  std::vector<uint8_t> modules;  // size * size, 1 = dark, 0 = light

  bool At(int x, int y) const {
    return x >= 0 && y >= 0 && x < size && y < size && modules[static_cast<size_t>(y * size + x)] != 0;
  }
};

namespace qr_detail {

// ISO/IEC 18004 Table 9 — ECC Level M parameters for Versions 1..12.
struct VersionInfoM {
  int version;
  int total_data_codewords;
  int ec_per_block;
  int g1_blocks;
  int g1_data;
  int g2_blocks;
  int g2_data;
};

inline constexpr std::array<VersionInfoM, 12> kVersionsM{{
    {1, 16, 10, 1, 16, 0, 0},
    {2, 28, 16, 1, 28, 0, 0},
    {3, 44, 26, 1, 44, 0, 0},
    {4, 64, 18, 2, 32, 0, 0},
    {5, 86, 24, 2, 43, 0, 0},
    {6, 108, 16, 4, 27, 0, 0},
    {7, 124, 18, 4, 31, 0, 0},
    {8, 154, 22, 2, 38, 2, 39},
    {9, 182, 22, 3, 36, 2, 37},
    {10, 216, 26, 4, 43, 1, 44},
    {11, 254, 30, 1, 50, 4, 51},
    {12, 290, 22, 6, 36, 2, 37},
}};

// Alignment pattern center coordinates for Versions 2..12.
inline std::vector<int> AlignmentCoords(int version) {
  switch (version) {
    case 1: return {};
    case 2: return {6, 18};
    case 3: return {6, 22};
    case 4: return {6, 26};
    case 5: return {6, 30};
    case 6: return {6, 34};
    case 7: return {6, 22, 38};
    case 8: return {6, 24, 42};
    case 9: return {6, 26, 46};
    case 10: return {6, 28, 50};
    case 11: return {6, 30, 54};
    case 12: return {6, 32, 58};
    default: return {};
  }
}

inline uint8_t GfMul(uint8_t a, uint8_t b) {
  uint8_t r = 0;
  for (int i = 0; i < 8; ++i) {
    if (b & 1) r ^= a;
    const bool hi = (a & 0x80) != 0;
    a = static_cast<uint8_t>(a << 1);
    if (hi) a ^= 0x1d;
    b >>= 1;
  }
  return r;
}

inline std::vector<uint8_t> RsGenerator(int degree) {
  std::vector<uint8_t> gen(static_cast<size_t>(degree), 0);
  gen.back() = 1;
  uint8_t root = 1;
  for (int i = 0; i < degree; ++i) {
    for (int j = 0; j < degree; ++j) {
      gen[static_cast<size_t>(j)] = GfMul(gen[static_cast<size_t>(j)], root);
      if (j + 1 < degree) gen[static_cast<size_t>(j)] ^= gen[static_cast<size_t>(j + 1)];
    }
    root = GfMul(root, 0x02);
  }
  return gen;
}

inline std::vector<uint8_t> RsRemainder(const std::vector<uint8_t>& data,
                                        const std::vector<uint8_t>& gen) {
  std::vector<uint8_t> rem(gen.size(), 0);
  for (uint8_t b : data) {
    const uint8_t factor = b ^ rem[0];
    std::copy(rem.begin() + 1, rem.end(), rem.begin());
    rem.back() = 0;
    for (size_t i = 0; i < gen.size(); ++i) rem[i] ^= GfMul(gen[i], factor);
  }
  return rem;
}

inline uint32_t FormatBitsLevelM(int mask) {
  // ECC Level M format indicator is 00 (0).
  const uint32_t data = static_cast<uint32_t>((0 << 3) | (mask & 7));
  uint32_t rem = data;
  for (int i = 0; i < 10; ++i) rem = (rem << 1) ^ ((rem >> 9) * 0x537u);
  return ((data << 10) | rem) ^ 0x5412u;
}

inline uint32_t VersionBits(int version) {
  uint32_t rem = static_cast<uint32_t>(version);
  for (int i = 0; i < 12; ++i) rem = (rem << 1) ^ ((rem >> 11) * 0x1f25u);
  return (static_cast<uint32_t>(version) << 12) | rem;
}

inline bool MaskCondition(int mask, int x, int y) {
  switch (mask) {
    case 0: return ((x + y) % 2) == 0;
    case 1: return (y % 2) == 0;
    case 2: return (x % 3) == 0;
    case 3: return ((x + y) % 3) == 0;
    case 4: return ((y / 2 + x / 3) % 2) == 0;
    case 5: return ((x * y) % 2 + (x * y) % 3) == 0;
    case 6: return (((x * y) % 2 + (x * y) % 3) % 2) == 0;
    case 7: return (((x + y) % 2 + (x * y) % 3) % 2) == 0;
    default: return false;
  }
}

inline int PenaltyScore(const std::vector<uint8_t>& m, int sz) {
  int score = 0;
  auto at = [&](int x, int y) { return m[static_cast<size_t>(y * sz + x)]; };

  // N1: 5+ consecutive same-color modules in rows and columns.
  for (int y = 0; y < sz; ++y) {
    int run = 1;
    for (int x = 1; x < sz; ++x) {
      if (at(x, y) == at(x - 1, y)) {
        ++run;
      } else {
        if (run >= 5) score += 3 + (run - 5);
        run = 1;
      }
    }
    if (run >= 5) score += 3 + (run - 5);
  }
  for (int x = 0; x < sz; ++x) {
    int run = 1;
    for (int y = 1; y < sz; ++y) {
      if (at(x, y) == at(x, y - 1)) {
        ++run;
      } else {
        if (run >= 5) score += 3 + (run - 5);
        run = 1;
      }
    }
    if (run >= 5) score += 3 + (run - 5);
  }

  // N2: 2x2 same-color blocks.
  for (int y = 0; y < sz - 1; ++y) {
    for (int x = 0; x < sz - 1; ++x) {
      const uint8_t c = at(x, y);
      if (c == at(x + 1, y) && c == at(x, y + 1) && c == at(x + 1, y + 1)) score += 3;
    }
  }

  // N3: finder-like 1:1:3:1:1 patterns with 4 light modules on either side.
  static constexpr std::array<uint8_t, 11> kPatA{1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0};
  static constexpr std::array<uint8_t, 11> kPatB{0, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1};
  for (int y = 0; y < sz; ++y) {
    for (int x = 0; x <= sz - 11; ++x) {
      bool ma = true, mb = true;
      for (int k = 0; k < 11; ++k) {
        const uint8_t v = at(x + k, y);
        if (v != kPatA[static_cast<size_t>(k)]) ma = false;
        if (v != kPatB[static_cast<size_t>(k)]) mb = false;
      }
      if (ma || mb) score += 40;
    }
  }
  for (int x = 0; x < sz; ++x) {
    for (int y = 0; y <= sz - 11; ++y) {
      bool ma = true, mb = true;
      for (int k = 0; k < 11; ++k) {
        const uint8_t v = at(x, y + k);
        if (v != kPatA[static_cast<size_t>(k)]) ma = false;
        if (v != kPatB[static_cast<size_t>(k)]) mb = false;
      }
      if (ma || mb) score += 40;
    }
  }

  // N4: dark module balance deviation from 50%.
  int dark = 0;
  for (uint8_t v : m) dark += (v != 0);
  const int total = sz * sz;
  const int pct = (dark * 100) / total;
  const int diff = std::abs(pct - 50) / 5;
  score += diff * 10;
  return score;
}

}  // namespace qr_detail

inline std::optional<QrMatrix> EncodeQrCode(std::string_view text) {
  // Select smallest Version (1..12) whose Level-M byte capacity fits text.
  const qr_detail::VersionInfoM* chosen = nullptr;
  for (const auto& v : qr_detail::kVersionsM) {
    const int count_bits = (v.version <= 9) ? 8 : 16;
    const size_t total_bits = 4 + static_cast<size_t>(count_bits) + text.size() * 8;
    if (total_bits <= static_cast<size_t>(v.total_data_codewords) * 8) {
      chosen = &v;
      break;
    }
  }
  if (!chosen) return std::nullopt;

  // Build data bit stream: Mode 0100 (Byte), length, bytes, terminator, pad bytes.
  std::vector<uint8_t> bits;
  bits.reserve(static_cast<size_t>(chosen->total_data_codewords) * 8);
  auto push_bits = [&](uint32_t value, int count) {
    for (int i = count - 1; i >= 0; --i) bits.push_back(static_cast<uint8_t>((value >> i) & 1u));
  };
  push_bits(0b0100, 4);
  push_bits(static_cast<uint32_t>(text.size()), chosen->version <= 9 ? 8 : 16);
  for (unsigned char ch : text) push_bits(ch, 8);

  const size_t capacity_bits = static_cast<size_t>(chosen->total_data_codewords) * 8;
  const size_t term = std::min<size_t>(4, capacity_bits - bits.size());
  for (size_t i = 0; i < term; ++i) bits.push_back(0);
  while (bits.size() % 8 != 0) bits.push_back(0);

  std::vector<uint8_t> data_cw;
  data_cw.reserve(static_cast<size_t>(chosen->total_data_codewords));
  for (size_t i = 0; i < bits.size(); i += 8) {
    uint8_t b = 0;
    for (int k = 0; k < 8; ++k) b = static_cast<uint8_t>((b << 1) | bits[i + static_cast<size_t>(k)]);
    data_cw.push_back(b);
  }
  static constexpr uint8_t kPad[2]{0xEC, 0x11};
  int pad_idx = 0;
  while (static_cast<int>(data_cw.size()) < chosen->total_data_codewords) {
    data_cw.push_back(kPad[pad_idx & 1]);
    ++pad_idx;
  }

  // Split into RS blocks, compute EC codewords, and interleave.
  const auto gen = qr_detail::RsGenerator(chosen->ec_per_block);
  std::vector<std::vector<uint8_t>> data_blocks;
  std::vector<std::vector<uint8_t>> ec_blocks;
  size_t offset = 0;
  auto push_blocks = [&](int count, int len) {
    for (int i = 0; i < count; ++i) {
      std::vector<uint8_t> blk(data_cw.begin() + static_cast<ptrdiff_t>(offset),
                               data_cw.begin() + static_cast<ptrdiff_t>(offset + static_cast<size_t>(len)));
      offset += static_cast<size_t>(len);
      ec_blocks.push_back(qr_detail::RsRemainder(blk, gen));
      data_blocks.push_back(std::move(blk));
    }
  };
  push_blocks(chosen->g1_blocks, chosen->g1_data);
  push_blocks(chosen->g2_blocks, chosen->g2_data);

  std::vector<uint8_t> final_cw;
  const int max_data_len = std::max(chosen->g1_data, chosen->g2_data);
  for (int i = 0; i < max_data_len; ++i) {
    for (const auto& blk : data_blocks) {
      if (i < static_cast<int>(blk.size())) final_cw.push_back(blk[static_cast<size_t>(i)]);
    }
  }
  for (int i = 0; i < chosen->ec_per_block; ++i) {
    for (const auto& ec : ec_blocks) final_cw.push_back(ec[static_cast<size_t>(i)]);
  }

  // Allocate matrix + function module mask.
  const int sz = 17 + 4 * chosen->version;
  std::vector<uint8_t> base(static_cast<size_t>(sz * sz), 0);
  std::vector<uint8_t> is_func(static_cast<size_t>(sz * sz), 0);
  auto set_func = [&](int x, int y, bool dark) {
    if (x < 0 || y < 0 || x >= sz || y >= sz) return;
    base[static_cast<size_t>(y * sz + x)] = dark ? 1 : 0;
    is_func[static_cast<size_t>(y * sz + x)] = 1;
  };

  // Finder patterns + 1-module white separator.
  auto draw_finder = [&](int cx, int cy) {
    for (int dy = -4; dy <= 4; ++dy) {
      for (int dx = -4; dx <= 4; ++dx) {
        const int d = std::max(std::abs(dx), std::abs(dy));
        set_func(cx + dx, cy + dy, d != 2 && d != 4);
      }
    }
  };
  draw_finder(3, 3);
  draw_finder(sz - 4, 3);
  draw_finder(3, sz - 4);

  // Timing patterns.
  for (int i = 0; i < sz; ++i) {
    if (!is_func[static_cast<size_t>(6 * sz + i)]) set_func(i, 6, (i % 2) == 0);
    if (!is_func[static_cast<size_t>(i * sz + 6)]) set_func(6, i, (i % 2) == 0);
  }

  // Alignment patterns.
  const auto coords = qr_detail::AlignmentCoords(chosen->version);
  for (size_t i = 0; i < coords.size(); ++i) {
    for (size_t j = 0; j < coords.size(); ++j) {
      if ((i == 0 && j == 0) || (i == 0 && j + 1 == coords.size()) ||
          (i + 1 == coords.size() && j == 0)) continue;
      const int cx = coords[i], cy = coords[j];
      for (int dy = -2; dy <= 2; ++dy) {
        for (int dx = -2; dx <= 2; ++dx) {
          const int d = std::max(std::abs(dx), std::abs(dy));
          set_func(cx + dx, cy + dy, d != 1);
        }
      }
    }
  }

  // Reserve format info areas & dark module.
  for (int i = 0; i <= 8; ++i) {
    if (i != 6) {
      set_func(8, i, false);
      set_func(i, 8, false);
    }
  }
  for (int i = 0; i < 8; ++i) {
    set_func(sz - 1 - i, 8, false);
    set_func(8, sz - 1 - i, false);
  }
  set_func(8, sz - 8, true);

  // Version info areas (Versions >= 7).
  if (chosen->version >= 7) {
    const uint32_t vbits = qr_detail::VersionBits(chosen->version);
    for (int i = 0; i < 18; ++i) {
      const bool dark = ((vbits >> i) & 1u) != 0;
      const int a = sz - 11 + (i % 3);
      const int b = i / 3;
      set_func(a, b, dark);
      set_func(b, a, dark);
    }
  }

  // Place interleaved data + EC bits in standard upward/downward 2-column zigzag.
  size_t bit_idx = 0;
  const size_t total_final_bits = final_cw.size() * 8;
  for (int right = sz - 1; right >= 1; right -= 2) {
    if (right == 6) right = 5;
    const bool upward = (((right + 1) & 2) == 0);
    for (int vert = 0; vert < sz; ++vert) {
      const int y = upward ? (sz - 1 - vert) : vert;
      for (int dx = 0; dx < 2; ++dx) {
        const int x = right - dx;
        if (is_func[static_cast<size_t>(y * sz + x)]) continue;
        bool dark = false;
        if (bit_idx < total_final_bits) {
          dark = ((final_cw[bit_idx >> 3] >> (7 - (bit_idx & 7))) & 1u) != 0;
          ++bit_idx;
        }
        base[static_cast<size_t>(y * sz + x)] = dark ? 1 : 0;
      }
    }
  }

  // Evaluate all 8 masks and choose the lowest ISO penalty score.
  auto write_format = [&](std::vector<uint8_t>& m, int mask) {
    const uint32_t fb = qr_detail::FormatBitsLevelM(mask);
    for (int i = 0; i <= 5; ++i) m[static_cast<size_t>(i * sz + 8)] = static_cast<uint8_t>((fb >> i) & 1u);
    m[static_cast<size_t>(7 * sz + 8)] = static_cast<uint8_t>((fb >> 6) & 1u);
    m[static_cast<size_t>(8 * sz + 8)] = static_cast<uint8_t>((fb >> 7) & 1u);
    m[static_cast<size_t>(8 * sz + 7)] = static_cast<uint8_t>((fb >> 8) & 1u);
    for (int i = 9; i < 15; ++i) m[static_cast<size_t>(8 * sz + (14 - i))] = static_cast<uint8_t>((fb >> i) & 1u);
    for (int i = 0; i < 8; ++i) m[static_cast<size_t>(8 * sz + (sz - 1 - i))] = static_cast<uint8_t>((fb >> i) & 1u);
    for (int i = 8; i < 15; ++i) m[static_cast<size_t>((sz - 15 + i) * sz + 8)] = static_cast<uint8_t>((fb >> i) & 1u);
    m[static_cast<size_t>((sz - 8) * sz + 8)] = 1;
  };

  int best_penalty = 0x7fffffff;
  std::vector<uint8_t> best;
  for (int mask = 0; mask < 8; ++mask) {
    auto candidate = base;
    for (int y = 0; y < sz; ++y) {
      for (int x = 0; x < sz; ++x) {
        if (!is_func[static_cast<size_t>(y * sz + x)] && qr_detail::MaskCondition(mask, x, y)) {
          candidate[static_cast<size_t>(y * sz + x)] ^= 1u;
        }
      }
    }
    write_format(candidate, mask);
    const int penalty = qr_detail::PenaltyScore(candidate, sz);
    if (penalty < best_penalty) {
      best_penalty = penalty;
      best = std::move(candidate);
    }
  }

  return QrMatrix{sz, std::move(best)};
}

// Render QR matrix to crisp RGBA8888 pixels with quiet zone (pure white bg, deep ink fg).
inline std::vector<uint8_t> RenderQrRgba(const QrMatrix& qr, int module_px, int quiet_modules,
                                         int& out_width, int& out_height) {
  out_width = (qr.size + 2 * quiet_modules) * module_px;
  out_height = out_width;
  std::vector<uint8_t> rgba(static_cast<size_t>(out_width * out_height * 4), 255);
  for (int my = 0; my < qr.size; ++my) {
    for (int mx = 0; mx < qr.size; ++mx) {
      if (!qr.At(mx, my)) continue;
      const int px0 = (mx + quiet_modules) * module_px;
      const int py0 = (my + quiet_modules) * module_px;
      for (int dy = 0; dy < module_px; ++dy) {
        for (int dx = 0; dx < module_px; ++dx) {
          const size_t idx = static_cast<size_t>(((py0 + dy) * out_width + (px0 + dx)) * 4);
          rgba[idx + 0] = 0x11;
          rgba[idx + 1] = 0x18;
          rgba[idx + 2] = 0x27;
          rgba[idx + 3] = 0xFF;
        }
      }
    }
  }
  return rgba;
}

}  // namespace crossdesk::share

#endif
