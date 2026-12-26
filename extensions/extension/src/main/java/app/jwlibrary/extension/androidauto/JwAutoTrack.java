package app.jwlibrary.extension.androidauto;

import android.graphics.Bitmap;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.os.Bundle;

import java.io.File;

/**
 * Immutable representation of a playable audio (or audio-from-video) item
 * resolved from JW Library's local databases.
 */
public final class JwAutoTrack {

    public final String mediaId;
    public final String title;
    public final String subtitle;
    public final String album;
    public final String filePath;
    public final String thumbnailPath;
    public final long durationMs;
    public final long startTrimMs;
    public final long endTrimMs;
    public final String keySymbol;
    public final int trackNumber;
    public final int bookNumber;
    public final int documentId;
    public final boolean isVideoAudio;

    public JwAutoTrack(
            String mediaId,
            String title,
            String subtitle,
            String album,
            String filePath,
            String thumbnailPath,
            long durationMs,
            long startTrimMs,
            long endTrimMs,
            String keySymbol,
            int trackNumber,
            int bookNumber,
            int documentId,
            boolean isVideoAudio
    ) {
        this.mediaId = mediaId;
        this.title = (title != null && !title.trim().isEmpty()) ? title.trim() : fallbackTitle(filePath);
        this.subtitle = subtitle != null ? subtitle.trim() : "";
        this.album = (album != null && !album.trim().isEmpty()) ? album.trim() : "JW Library";
        this.filePath = filePath;
        this.thumbnailPath = thumbnailPath;
        this.durationMs = Math.max(0L, durationMs);
        this.startTrimMs = Math.max(0L, startTrimMs);
        this.endTrimMs = Math.max(0L, endTrimMs);
        this.keySymbol = keySymbol != null ? keySymbol : "";
        this.trackNumber = trackNumber;
        this.bookNumber = bookNumber;
        this.documentId = documentId;
        this.isVideoAudio = isVideoAudio;
    }

    public boolean isRemoteStream() {
        return filePath != null
                && (filePath.startsWith("http://") || filePath.startsWith("https://"));
    }

    public boolean isPlayable() {
        return isRemoteStream()
                || (filePath != null && !filePath.isEmpty() && new File(filePath).isFile());
    }

    public boolean fileExists() {
        return isPlayable();
    }

    public MediaDescription toMediaDescription(Bitmap icon) {
        MediaDescription.Builder builder = new MediaDescription.Builder()
                .setMediaId(mediaId)
                .setTitle(title);

        if (!subtitle.isEmpty()) {
            builder.setSubtitle(subtitle);
        } else if (!album.isEmpty()) {
            builder.setSubtitle(album);
        }

        if (icon != null) {
            builder.setIconBitmap(icon);
        }

        Bundle extras = new Bundle();
        extras.putString(MediaMetadata.METADATA_KEY_ALBUM, album);
        if (durationMs > 0L) {
            extras.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs);
        }
        builder.setExtras(extras);
        return builder.build();
    }

    public MediaMetadata toMediaMetadata(Bitmap albumArt, long resolvedDurationMs) {
        long effectiveDuration = resolvedDurationMs > 0L ? resolvedDurationMs : durationMs;
        if (endTrimMs > startTrimMs && (effectiveDuration <= 0L || endTrimMs < effectiveDuration)) {
            effectiveDuration = endTrimMs;
        }

        MediaMetadata.Builder builder = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, mediaId)
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle.isEmpty() ? album : subtitle)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle.isEmpty() ? album : subtitle);

        if (trackNumber > 0) {
            builder.putLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER, trackNumber);
        }
        if (effectiveDuration > 0L) {
            builder.putLong(MediaMetadata.METADATA_KEY_DURATION, effectiveDuration);
        }
        if (albumArt != null) {
            builder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, albumArt);
            builder.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, albumArt);
        }
        return builder.build();
    }

    private static String fallbackTitle(String filePath) {
        if (filePath == null || filePath.isEmpty()) {
            return "Audio Track";
        }
        String name = new File(filePath).getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return name.replace('_', ' ');
    }
}
