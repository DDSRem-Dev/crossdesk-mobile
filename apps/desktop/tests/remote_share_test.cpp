#include <iostream>
#include <string>
#include "../src/gui/features/share/qr_code.h"
#include "../src/gui/features/share/remote_share_link.h"

int main() {
  using namespace crossdesk::share;

  // 1. Official server + password round-trip
  RemoteSharePayload p1;
  p1.remote_id = "793 491 614";
  p1.device_name = "Rem-MacBook";
  p1.password = "Ab12Cd";
  const std::string card1 = FormatShareCard(p1, true);
  const auto parsed1 = ExtractAndParseShareLink(card1);
  if (!parsed1 || parsed1->remote_id != "793491614" || parsed1->device_name != "Rem-MacBook" ||
      parsed1->password != "Ab12Cd" || parsed1->IsSelfHosted() || parsed1->view_only) {
    std::cerr << "Failed official server round-trip\n";
    return 1;
  }

  // 2. Self-hosted server with custom port embedded inside noisy chat message
  RemoteSharePayload p2;
  p2.remote_id = "891263575";
  p2.device_name = "DDSRem-Thinkpad";
  p2.password = "Xy98Za";
  p2.server_host = "crossdesk.xnn.ee";
  p2.server_port = 9095;
  p2.view_only = true;
  const std::string chat = "帮我连一下这台电脑：\n" + FormatShareCard(p2, false) + "\n谢谢！";
  const auto parsed2 = ExtractAndParseShareLink(chat);
  if (!parsed2 || parsed2->remote_id != "891263575" || !parsed2->IsSelfHosted() ||
      parsed2->server_host != "crossdesk.xnn.ee" || parsed2->EffectiveServerPort() != 9095 ||
      parsed2->password != "Xy98Za" || !parsed2->view_only) {
    std::cerr << "Failed self-hosted server round-trip\n";
    return 1;
  }

  // 3. Reject invalid inputs cleanly
  if (ExtractAndParseShareLink("hello world").has_value() ||
      ExtractAndParseShareLink("crossdesk://connect?v=1&p=!!!").has_value() ||
      ExtractAndParseShareLink("crossdesk://connect?v=1&p=e30").has_value()) {
    std::cerr << "Invalid inputs must fail parsing\n";
    return 1;
  }

  // 4. QR code encoding & structural validation across versions (short & long URIs)
  for (const std::string& uri : {
           EncodeShareUri(p1),
           EncodeShareUri(p2),
           std::string("crossdesk://connect?v=1&p=") + std::string(180, 'A')}) {
    const auto qr = EncodeQrCode(uri);
    if (!qr || qr->size < 21 || qr->modules.size() != static_cast<size_t>(qr->size * qr->size)) {
      std::cerr << "QR encode failed for length " << uri.size() << "\n";
      return 1;
    }
    // Check top-left 7x7 finder outer ring and center 3x3
    if (!qr->At(0, 0) || !qr->At(6, 6) || qr->At(1, 1) || !qr->At(3, 3) || qr->At(7, 0)) {
      std::cerr << "QR finder pattern invariant failed\n";
      return 1;
    }
    // Check dark module at (8, size - 8)
    if (!qr->At(8, qr->size - 8)) {
      std::cerr << "QR dark module invariant failed\n";
      return 1;
    }
    int w = 0, h = 0;
    const auto rgba = RenderQrRgba(*qr, 4, 4, w, h);
    if (w != (qr->size + 8) * 4 || h != w || rgba.size() != static_cast<size_t>(w * h * 4)) {
      std::cerr << "QR RGBA render dimensions invalid\n";
      return 1;
    }
  }

  std::cout << "Remote share protocol and QR encoder tests passed.\n";
  return 0;
}
