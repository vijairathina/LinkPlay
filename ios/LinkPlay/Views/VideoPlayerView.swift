//
//  VideoPlayerView.swift
//  LinkPlay iOS
//
//  Hardware-accelerated native AVPlayer with Previous/Next video controls for iPhone.
//

import SwiftUI
import AVKit
import CoreMedia

public struct VideoPlayerView: View {
    @Environment(\.dismiss) private var dismiss
    
    public let playlist: [(url: String, title: String)]
    @State private var currentIndex: Int
    @State private var player: AVPlayer?
    @State private var isPlaying: Bool = true
    @State private var showControls: Bool = true
    
    public init(streamUrl: String, title: String, playlist: [(url: String, title: String)] = []) {
        if playlist.isEmpty {
            self.playlist = [(streamUrl, title)]
            _currentIndex = State(initialValue: 0)
        } else {
            self.playlist = playlist
            let idx = playlist.firstIndex(where: { $0.url == streamUrl }) ?? 0
            _currentIndex = State(initialValue: idx)
        }
    }
    
    private var currentItem: (url: String, title: String) {
        if currentIndex >= 0 && currentIndex < playlist.count {
            return playlist[currentIndex]
        }
        return ("", "Video")
    }
    
    public var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            
            if let p = player {
                NativeAVPlayerRepresentable(player: p)
                    .ignoresSafeArea()
                    .onTapGesture {
                        withAnimation(.easeInOut(duration: 0.25)) {
                            showControls.toggle()
                        }
                    }
            } else {
                ProgressView()
                    .progressViewStyle(CircularProgressViewStyle(tint: .cyan))
            }
            
            // Custom On-Screen Video Controls Overlay
            if showControls {
                VStack {
                    // Top Header
                    HStack {
                        Button {
                            player?.pause()
                            dismiss()
                        } label: {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 18, weight: .bold))
                                .foregroundColor(.white)
                                .padding(12)
                                .background(Color.black.opacity(0.65))
                                .clipShape(Circle())
                        }
                        
                        VStack(alignment: .leading, spacing: 2) {
                            Text(currentItem.title)
                                .font(.headline)
                                .foregroundColor(.white)
                                .lineLimit(1)
                            
                            if playlist.count > 1 {
                                Text("Video \(currentIndex + 1) of \(playlist.count)")
                                    .font(.caption)
                                    .foregroundColor(.cyan)
                            }
                        }
                        .padding(.leading, 8)
                        
                        Spacer()
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 16)
                    
                    Spacer()
                    
                    // Center Floating Controls: Previous Video, 15s Back, Play/Pause, 15s Forward, Next Video
                    HStack(spacing: 24) {
                        // Previous Video Button
                        Button {
                            playPrevious()
                        } label: {
                            Image(systemName: "backward.end.fill")
                                .font(.system(size: 26))
                                .foregroundColor(hasPrevious ? .white : .gray.opacity(0.4))
                                .padding(12)
                                .background(Color.black.opacity(0.65))
                                .clipShape(Circle())
                        }
                        .disabled(!hasPrevious)
                        
                        // 15s Back
                        Button {
                            seek(by: -15)
                        } label: {
                            Image(systemName: "gobackward.15")
                                .font(.system(size: 24))
                                .foregroundColor(.white)
                                .padding(10)
                                .background(Color.black.opacity(0.5))
                                .clipShape(Circle())
                        }
                        
                        // Play / Pause Button
                        Button {
                            togglePlayPause()
                        } label: {
                            Image(systemName: isPlaying ? "pause.circle.fill" : "play.circle.fill")
                                .font(.system(size: 60))
                                .foregroundColor(.cyan)
                                .shadow(color: .cyan.opacity(0.55), radius: 10)
                        }
                        
                        // 15s Forward
                        Button {
                            seek(by: 15)
                        } label: {
                            Image(systemName: "goforward.15")
                                .font(.system(size: 24))
                                .foregroundColor(.white)
                                .padding(10)
                                .background(Color.black.opacity(0.5))
                                .clipShape(Circle())
                        }
                        
                        // Next Video Button
                        Button {
                            playNext()
                        } label: {
                            Image(systemName: "forward.end.fill")
                                .font(.system(size: 26))
                                .foregroundColor(hasNext ? .white : .gray.opacity(0.4))
                                .padding(12)
                                .background(Color.black.opacity(0.65))
                                .clipShape(Circle())
                        }
                        .disabled(!hasNext)
                    }
                    .padding(.bottom, 48)
                }
                .transition(.opacity)
            }
        }
        .onAppear {
            setupAudioSession()
            loadCurrentMedia()
        }
        .onDisappear {
            player?.pause()
            player = nil
        }
    }
    
    private var hasPrevious: Bool {
        currentIndex > 0
    }
    
    private var hasNext: Bool {
        currentIndex + 1 < playlist.count
    }
    
    private func setupAudioSession() {
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
            try AVAudioSession.sharedInstance().setActive(true)
        } catch {
            print("[VideoPlayerView] Audio session error: \(error)")
        }
    }
    
    private func loadCurrentMedia() {
        guard let url = URL(string: currentItem.url) else { return }
        if player == nil {
            player = AVPlayer(url: url)
        } else {
            player?.replaceCurrentItem(with: AVPlayerItem(url: url))
        }
        player?.play()
        isPlaying = true
    }
    
    private func togglePlayPause() {
        guard let p = player else { return }
        if isPlaying {
            p.pause()
            isPlaying = false
        } else {
            p.play()
            isPlaying = true
        }
    }
    
    private func playNext() {
        if hasNext {
            currentIndex += 1
            loadCurrentMedia()
        }
    }
    
    private func playPrevious() {
        if let p = player, CMTimeGetSeconds(p.currentTime()) > 5 {
            p.seek(to: .zero)
            return
        }
        if hasPrevious {
            currentIndex -= 1
            loadCurrentMedia()
        } else {
            player?.seek(to: .zero)
        }
    }
    
    private func seek(by seconds: Double) {
        guard let p = player else { return }
        let current = CMTimeGetSeconds(p.currentTime())
        let target = CMTime(seconds: max(0, current + seconds), preferredTimescale: 600)
        p.seek(to: target)
    }
}

public struct NativeAVPlayerRepresentable: UIViewControllerRepresentable {
    public let player: AVPlayer
    
    public func makeUIViewController(context: Context) -> AVPlayerViewController {
        let controller = AVPlayerViewController()
        controller.player = player
        controller.showsPlaybackControls = false
        controller.allowsPictureInPicturePlayback = true
        return controller
    }
    
    public func updateUIViewController(_ uiViewController: AVPlayerViewController, context: Context) {
        uiViewController.player = player
    }
}
