import SwiftUI

public struct LyricsView: View {
    @State private var lyrics: ParsedLyrics = AudioPlayerEngine.shared.parsedLyrics
    @State private var activeIndex: Int = -1

    public init() {}

    private var hasValidLyrics: Bool {
        !lyrics.lines.isEmpty &&
        !(lyrics.lines.count == 1 && lyrics.lines[0].text == "No lyrics available")
    }

    public var body: some View {
        VStack(spacing: 0) {
            if !hasValidLyrics {
                VStack {
                    Spacer()
                    Text("No lyrics available")
                        .font(.subheadline)
                        .foregroundColor(.secondary)
                    Spacer()
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollViewReader { proxy in
                    ScrollView(showsIndicators: false) {
                        LazyVStack(alignment: .leading, spacing: 18) {
                            ForEach(Array(lyrics.lines.enumerated()), id: \.element.id) { index, line in
                                let isActive = (index == activeIndex)

                                Button {
                                    AudioPlayerEngine.shared.seek(to: line.start)
                                } label: {
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(line.text)
                                            .font(.system(size: 19, weight: isActive ? .bold : .medium))
                                            .foregroundColor(isActive ? .appleMusicRed : .primary.opacity(0.42))
                                            .multilineTextAlignment(.leading)
                                            .lineSpacing(4)

                                        ForEach(line.translates, id: \.self) { translation in
                                            Text(translation)
                                                .font(.system(size: 14, weight: isActive ? .semibold : .regular))
                                                .foregroundColor(isActive ? .appleMusicRed.opacity(0.85) : .secondary.opacity(0.7))
                                                .multilineTextAlignment(.leading)
                                        }
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.trailing, 24)
                                    .scaleEffect(isActive ? 1.12 : 0.96, anchor: .leading)
                                    .padding(.vertical, isActive ? 4 : 1)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .id(line.id)
                                .animation(.spring(response: 0.34, dampingFraction: 0.78), value: activeIndex)
                            }
                        }
                        .padding(.horizontal, 24)
                        .padding(.vertical, 36)
                    }
                    .onAppear {
                        DispatchQueue.main.async {
                            scrollToCurrentLine(proxy: proxy, animated: false)
                        }
                    }
                    .onChange(of: activeIndex) { _, _ in
                        scrollToCurrentLine(proxy: proxy, animated: true)
                    }
                    .onChange(of: lyrics) { _, _ in
                        DispatchQueue.main.async {
                            scrollToCurrentLine(proxy: proxy, animated: false)
                        }
                    }
                    .mask(
                        LinearGradient(
                            gradient: Gradient(stops: [
                                .init(color: .clear, location: 0.0),
                                .init(color: .black, location: 0.08),
                                .init(color: .black, location: 0.90),
                                .init(color: .clear, location: 1.0)
                            ]),
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                }
            }
        }
        .onAppear {
            let current = AudioPlayerEngine.shared.parsedLyrics
            lyrics = current
            activeIndex = computeActiveIndex(for: current, at: AudioProgressTracker.shared.currentTime)
        }
        .onReceive(AudioPlayerEngine.shared.$parsedLyrics) { newLyrics in
            self.lyrics = newLyrics
            self.activeIndex = computeActiveIndex(for: newLyrics, at: AudioProgressTracker.shared.currentTime)
        }
        .onReceive(AudioProgressTracker.shared.$currentTime) { time in
            let nextIndex = computeActiveIndex(for: lyrics, at: time)
            if nextIndex != activeIndex {
                activeIndex = nextIndex
            }
        }
    }

    private func computeActiveIndex(for parsed: ParsedLyrics, at time: TimeInterval) -> Int {
        guard !parsed.lines.isEmpty else { return -1 }
        if parsed.lines.count == 1 && parsed.lines[0].text == "No lyrics available" {
            return -1
        }
        return LyricsService.shared.activeLineIndex(in: parsed.lines, position: time)
    }

    private func scrollToCurrentLine(proxy: ScrollViewProxy, animated: Bool) {
        guard hasValidLyrics else { return }
        let targetId: UUID?
        let anchor: UnitPoint
        if activeIndex >= 0 && activeIndex < lyrics.lines.count {
            targetId = lyrics.lines[activeIndex].id
            anchor = UnitPoint(x: 0.5, y: 0.35)
        } else {
            targetId = lyrics.lines.first?.id
            anchor = .top
        }
        guard let id = targetId else { return }
        if animated {
            withAnimation(.easeInOut(duration: 0.35)) {
                proxy.scrollTo(id, anchor: anchor)
            }
        } else {
            proxy.scrollTo(id, anchor: anchor)
        }
    }
}
