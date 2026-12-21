import SwiftUI

struct AnnouncementBadge: View {
    @ObservedObject var inbox: AnnouncementInbox
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        Image(systemName: inbox.state.unread > 0 ? "bell.badge" : "bell")
            .font(.system(size: 16, weight: .semibold))
            .foregroundStyle(LGColors.inkPrimary)
            .frame(width: 38, height: 38)
            .background {
                if reduceTransparency {
                    Circle().fill(LGColors.insetCardSolid)
                } else if #available(iOS 26.0, *) {
                    Color.clear
                        .glassEffect(.regular.interactive(), in: Circle())
                } else {
                    Circle().fill(.ultraThinMaterial)
                    Circle().fill(isDark ? Color.white.opacity(0.08) : Color.white.opacity(0.72))
                }
            }
            .overlay {
                Circle().strokeBorder(LGColors.glassBorder, lineWidth: 0.65)
            }
            .overlay(alignment: .topTrailing) {
                if inbox.state.unread > 0 {
                    Text(inbox.state.unread > 99 ? "99+" : "\(inbox.state.unread)")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 4)
                        .frame(minWidth: 16, minHeight: 16)
                        .background(LGColors.coral, in: Capsule())
                        .offset(x: 4, y: -4)
                }
            }
            .contentShape(Circle())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(NSLocalizedString("通知公告", comment: ""))
            .accessibilityValue(inbox.state.unread > 0 ? String(format: NSLocalizedString("%1$@ 条未读", comment: ""), String(describing: inbox.state.unread)) : NSLocalizedString("无未读公告", comment: ""))
    }
}

struct AnnouncementSelection: Hashable {
    let id: Int64
    let revision: Int64
}

private enum AnnouncementDate {
    static let formatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm"
        return formatter
    }()

    static func string(_ item: Announcement) -> String { formatter.string(from: item.date) }
}

struct AnnouncementInboxView: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject var inbox: AnnouncementInbox
    @State private var pendingDelete: Announcement?

    var body: some View {
        List {
            Group {
                if inbox.state.readSaveFailed {
                    Text(NSLocalizedString("无法保存本地阅读状态，请重试。", comment: ""))
                        .foregroundStyle(MobileTheme.error)
                }
                if inbox.state.deleteFailed {
                    Text(NSLocalizedString("无法删除这条公告，请重试。", comment: ""))
                        .foregroundStyle(MobileTheme.error)
                }
                if inbox.state.failed && session.announcementsConnected {
                    HStack {
                        Text(NSLocalizedString("公告加载失败，请重试。", comment: ""))
                        Spacer()
                        Button(NSLocalizedString("重试", comment: "")) { session.refreshAnnouncements() }
                            .disabled(!session.announcementsConnected)
                    }
                }
            }
            .listRowBackground(MobileTheme.surface)
            Section {
                ForEach(inbox.state.items) { item in
                    NavigationLink(value: HomeDestination.announcement(
                        AnnouncementSelection(id: item.id, revision: item.revision))) {
                        HStack(alignment: .top, spacing: 10) {
                            Circle()
                                .fill(item.read ? Color.clear : Color.accentColor)
                                .frame(width: 7, height: 7)
                                .padding(.top, 7)
                                .accessibilityHidden(true)
                            VStack(alignment: .leading, spacing: 7) {
                                Text(verbatim: item.title)
                                    .fontWeight(item.read ? .regular : .semibold)
                                    .foregroundStyle(MobileTheme.ink)
                                    .lineLimit(2)
                                Text(AnnouncementDate.string(item))
                                    .font(.caption)
                                    .foregroundStyle(MobileTheme.secondary)
                            }
                        }
                        .padding(.vertical, 5)
                        .accessibilityElement(children: .combine)
                        .accessibilityValue(item.read ? NSLocalizedString("已读", comment: "") : NSLocalizedString("未读", comment: ""))
                    }
                    .swipeActions {
                        Button(NSLocalizedString("删除", comment: ""), role: .destructive) { pendingDelete = item }
                    }
                    .contextMenu {
                        Button(NSLocalizedString("删除公告", comment: ""), role: .destructive) { pendingDelete = item }
                    }
                }
                if inbox.state.loading {
                    HStack { Spacer(); ProgressView(NSLocalizedString("加载中…", comment: "")); Spacer() }
                } else if inbox.state.items.count < inbox.state.total && !inbox.state.failed {
                    Button(NSLocalizedString("加载更多", comment: "")) { inbox.loadMore() }
                        .frame(maxWidth: .infinity)
                        .disabled(!session.announcementsConnected)
                        .onAppear { inbox.loadMore() }
                } else if inbox.state.loaded && inbox.state.total == 0 &&
                            !inbox.state.failed && session.announcementsConnected {
                    Text(NSLocalizedString("暂无公告", comment: ""))
                        .foregroundStyle(MobileTheme.secondary)
                        .frame(maxWidth: .infinity, minHeight: 120)
                }
            } header: {
                HStack(spacing: 8) {
                    Text(String(format: NSLocalizedString("共 %1$@ 条 · %2$@ 条未读", comment: ""), String(describing: inbox.state.total), String(describing: inbox.state.unread)))
                    Spacer(minLength: 0)
                    if inbox.state.unread > 0 {
                        Button(action: inbox.markAllRead) {
                            Text(NSLocalizedString("全部已读", comment: ""))
                                .font(.subheadline.weight(.medium))
                                .multilineTextAlignment(.trailing)
                                .frame(minWidth: 44, minHeight: 44, alignment: .trailing)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.borderless)
                        .foregroundStyle(Color.accentColor)
                    }
                }
                .frame(minHeight: 44)
                .textCase(nil)
            }
            .listRowBackground(MobileTheme.surface)
        }
        .scrollContentBackground(.hidden)
        .readableContentWidth()
        .background(LGAuroraBackground(preset: .substageIndigo))
        .navigationTitle(NSLocalizedString("通知公告", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Button { session.refreshAnnouncements() } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .accessibilityLabel(NSLocalizedString("刷新公告", comment: ""))
                .disabled(inbox.state.loading || !session.announcementsConnected)
            }
        }
        .refreshable {
            session.refreshAnnouncements()
            while inbox.state.loading && !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 100_000_000)
            }
        }
        .onAppear { session.refreshAnnouncements() }
        .alert(NSLocalizedString("删除公告", comment: ""), isPresented: Binding(
            get: { pendingDelete != nil },
            set: { if !$0 { pendingDelete = nil } }
        )) {
            Button(NSLocalizedString("取消", comment: ""), role: .cancel) { pendingDelete = nil }
            Button(NSLocalizedString("删除", comment: ""), role: .destructive) {
                if let item = pendingDelete { inbox.dismiss(item) }
                pendingDelete = nil
            }
        } message: {
            Text(NSLocalizedString("删除这条公告？", comment: ""))
        }
    }
}

struct AnnouncementDetailView: View {
    @ObservedObject var inbox: AnnouncementInbox
    let selection: AnnouncementSelection
    @Environment(\.openURL) private var openURL

    private var item: Announcement? {
        inbox.state.items.first { $0.id == selection.id && $0.revision == selection.revision }
    }

    var body: some View {
        ScrollView {
            if let item {
                VStack(alignment: .leading, spacing: 16) {
                    Text(verbatim: item.title)
                        .font(.title2.weight(.semibold))
                    Text("\(AnnouncementDate.string(item)) · \(NSLocalizedString(item.read ? "已读" : "未读", comment: ""))")
                        .font(.caption)
                        .foregroundStyle(MobileTheme.secondary)
                    if inbox.state.readSaveFailed {
                        Text(NSLocalizedString("无法保存本地阅读状态，请重试。", comment: ""))
                            .foregroundStyle(MobileTheme.error)
                        Button(NSLocalizedString("重试保存阅读状态", comment: "")) { inbox.markRead(item) }
                    }
                    if item.body.isEmpty {
                        if inbox.state.loading { ProgressView() }
                        else if inbox.connected {
                            Button(NSLocalizedString("重试", comment: "")) { inbox.markRead(item) }
                        } else {
                            Text(NSLocalizedString("连接服务器后可获取最新公告。", comment: ""))
                        }
                    }
                    Text(AnnouncementText.format(item.body))
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .environment(\.openURL, OpenURLAction { url in
                            guard AnnouncementText.isWebURL(url) else { return .discarded }
                            openURL(url)
                            return .handled
                        })
                }
                .padding(20)
                .readableContentWidth()
            } else {
                Text(NSLocalizedString("这条公告已更新或删除，请返回公告列表查看。", comment: ""))
                    .foregroundStyle(MobileTheme.secondary)
                    .padding(20)
                    .readableContentWidth()
            }
        }
        .background(LGAuroraBackground(preset: .substageIndigo))
        .navigationTitle(NSLocalizedString("公告详情", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if let item { inbox.markRead(item) }
        }
    }
}
