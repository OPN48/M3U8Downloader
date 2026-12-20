package top.xuqingquan.m3u8downloader;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.util.Log;

import androidx.lifecycle.MutableLiveData;

import com.arialyy.annotations.Download;
import com.arialyy.annotations.M3U8;
import com.arialyy.aria.core.Aria;
import com.arialyy.aria.core.AriaManager;
import com.arialyy.aria.core.download.DownloadEntity;
import com.arialyy.aria.core.download.m3u8.M3U8VodOption;
import com.arialyy.aria.core.processor.IBandWidthUrlConverter;
import com.arialyy.aria.core.processor.IKeyUrlConverter;
import com.arialyy.aria.core.processor.IVodTsUrlConverter;
import com.arialyy.aria.core.task.DownloadTask;
import com.arialyy.aria.util.ALog;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import top.xuqingquan.m3u8downloader.entity.VideoDownloadEntity;
import top.xuqingquan.m3u8downloader.hls.Aes128Decryptor;
import top.xuqingquan.m3u8downloader.hls.HlsException;
import top.xuqingquan.m3u8downloader.hls.HlsKey;
import top.xuqingquan.m3u8downloader.hls.HlsPlaylist;
import top.xuqingquan.m3u8downloader.hls.HlsPlaylistLoader;
import top.xuqingquan.m3u8downloader.hls.HlsSegment;
import top.xuqingquan.m3u8downloader.hls.HlsUrlResolver;
import top.xuqingquan.m3u8downloader.hls.HttpFetcher;
import top.xuqingquan.m3u8downloader.hls.SegmentMerger;
import top.xuqingquan.m3u8downloader.utils.Utils;

import static top.xuqingquan.m3u8downloader.entity.VideoDownloadEntity.*;

/**
 * Created by 许清泉 on 2019-12-07 22:37
 *
 * Aria remains the download engine for ordinary VOD playlists. This wrapper:
 * - inspects master/media playlists before download
 * - selects the highest BANDWIDTH variant
 * - resolves absolute, scheme-relative, root-relative, and relative URIs
 * - decrypts AES-128 segments (Aria 3.7.10 stores the key but does not decrypt)
 * - rejects SAMPLE-AES
 * - concatenates completed segments into one output file
 */
public class AriaFileDownload {
    private static final String TAG = "AriaFileDownload";

    private static final int MAX_PROGRESS = 4;
    private static final int PLAYLIST_RETRY = 3;

    private static final ConcurrentHashMap<String, VideoDownloadEntity> downloadList =
            new ConcurrentHashMap<String, VideoDownloadEntity>();
    private static final ConcurrentHashMap<String, String> ariaKeyToOriginal =
            new ConcurrentHashMap<String, String>();
    private static final ConcurrentHashMap<String, Session> sessions =
            new ConcurrentHashMap<String, Session>();

    public static MutableLiveData<VideoDownloadEntity> downloadCallback = new MutableLiveData<>();
    private static boolean hasInit = false;
    private static AriaFileDownload instance;

    private static final class Session {
        final String originalUrl;
        volatile String mediaUrl;
        volatile HlsPlaylist playlist;
        final Map<Integer, String> peerPaths = new ConcurrentHashMap<Integer, String>();
        final Map<String, byte[]> keys = new ConcurrentHashMap<String, byte[]>();
        volatile boolean finishing;

        Session(String originalUrl) {
            this.originalUrl = originalUrl;
        }
    }

    private AriaFileDownload() {
    }

    public static AriaFileDownload getInstance() {
        if (instance == null) {
            instance = new AriaFileDownload();
        }
        return instance;
    }

    public void register(Context context) {
        if (hasInit) {
            return;
        }
        AriaManager manager = Aria.init(context);
        manager.getAppConfig().setNetCheck(false).setUseAriaCrashHandler(true).setNotNetRetry(true)
                .setLogLevel(BuildConfig.DEBUG ? ALog.LOG_LEVEL_VERBOSE : ALog.LOG_CLOSE);

        manager.getDownloadConfig().setMaxTaskNum(MAX_PROGRESS).setReTryNum(3).setReTryInterval(2000);
        Aria.download(this).register();
        hasInit = true;
    }

    public static boolean isM3u8Url(String url) {
        return HlsUrlResolver.isM3u8Url(url);
    }

    /**
     * 获取最顶层的下载目录
     */
    public static File getBaseDownloadPath() {
        File file = new File(Environment.getExternalStorageDirectory(), "m3u8Downloader");
        if (!file.exists()) {
            file.mkdirs();
        }
        return file;
    }

    /**
     * 获取根据链接得到的下载存储路径
     */
    public static File getDownloadPath(String url) {
        File file = new File(getBaseDownloadPath(), Utils.md5(url));
        if (!file.exists()) {
            file.mkdirs();
        }
        return file;
    }

    private static String getDownloadFilePath(VideoDownloadEntity entity) {
        String fileName;
        if (isM3u8Url(entity.getOriginalUrl())) {
            fileName = entity.getName() + "-" + entity.getSubName() + ".mp4";
        } else {
            String path = Uri.parse(entity.getOriginalUrl()).getPath();
            if (path != null) {
                fileName = path.substring(path.lastIndexOf("/") + 1);
            } else {
                fileName = entity.getName() + "-" + entity.getSubName() + ".mp4";
            }
        }
        return new File(getDownloadPath(entity.getOriginalUrl()), fileName).getAbsolutePath();
    }

    public static void downloadVideo(VideoDownloadEntity entity) {
        if (entity.getStatus() == DELETE) {
            return;
        }
        if (!hasInit) {
            throw new ExceptionInInitializerError("没有初始化，需要调用AriaFileDownload.register(Context context)进行初始化");
        }
        String path = getDownloadFilePath(entity);
        File file = new File(path);
        if (file.exists() && file.length() > 0) {
            entity.setStatus(COMPLETE);
            entity.setCurrentProgress(1.0);
            entity.setCurrentSize(file.length());
            entity.setFileSize(file.length());
            entity.toFile();
            downloadCallback.postValue(entity);
            return;
        }
        if (entity.getCurrentProgress() == 1.0 && entity.getStatus() == COMPLETE) {
            entity.setStatus(COMPLETE);
            downloadCallback.postValue(entity);
            return;
        }
        downloadList.put(entity.getOriginalUrl(), entity);
        if (isM3u8Url(entity.getOriginalUrl())) {
            getInstance().downloadM3U8File(entity);
        } else {
            getInstance().downloadSingleVideo(entity);
        }
    }

    private void downloadSingleVideo(VideoDownloadEntity entity) {
        ariaKeyToOriginal.put(entity.getOriginalUrl(), entity.getOriginalUrl());
        DownloadEntity downloadEntity = Aria.download(this).getFirstDownloadEntity(entity.getOriginalUrl());
        if (downloadEntity == null || downloadEntity.getId() == -1L) {
            long taskId = Aria
                    .download(this)
                    .load(entity.getOriginalUrl())
                    .setFilePath(getDownloadFilePath(entity), true)
                    .create();
            entity.setTaskId(taskId);
        } else {
            entity.setTaskId(downloadEntity.getId());
            Aria.download(this).load(downloadEntity.getId()).resume();
        }
    }

    private void downloadM3U8File(final VideoDownloadEntity entity) {
        entity.setStatus(PREPARE);
        entity.toFile();
        downloadCallback.postValue(entity);
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Session session = inspectPlaylist(entity);
                    if (session.playlist.hasByteRange) {
                        downloadByteRangePlaylist(entity, session);
                    } else {
                        startAriaM3u8(entity, session);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "m3u8 prepare failed: " + entity.getOriginalUrl(), e);
                    failEntity(entity, e.getMessage());
                }
            }
        }, "m3u8-prepare");
        worker.start();
    }

    private Session inspectPlaylist(VideoDownloadEntity entity) throws HlsException {
        HlsException last = null;
        for (int attempt = 1; attempt <= PLAYLIST_RETRY; attempt++) {
            try {
                HlsPlaylistLoader.LoadedPlaylist loaded =
                        HlsPlaylistLoader.loadMediaPlaylist(entity.getOriginalUrl());
                Session session = sessions.get(entity.getOriginalUrl());
                if (session == null) {
                    session = new Session(entity.getOriginalUrl());
                    sessions.put(entity.getOriginalUrl(), session);
                }
                session.mediaUrl = loaded.mediaUrl;
                session.playlist = loaded.mediaPlaylist;
                entity.setRedirectUrl(loaded.mediaUrl);
                entity.setTsSize(loaded.mediaPlaylist.segments.size());
                entity.toFile();
                ariaKeyToOriginal.put(loaded.mediaUrl, entity.getOriginalUrl());
                ariaKeyToOriginal.put(entity.getOriginalUrl(), entity.getOriginalUrl());
                return session;
            } catch (HlsException e) {
                last = e;
                if (e.getMessage() != null && e.getMessage().contains("SAMPLE-AES")) {
                    throw e;
                }
                if (attempt < PLAYLIST_RETRY) {
                    try {
                        Thread.sleep(400L * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        }
        throw last;
    }

    private void startAriaM3u8(final VideoDownloadEntity entity, final Session session) {
        final String loadUrl = session.mediaUrl != null ? session.mediaUrl : entity.getOriginalUrl();
        DownloadEntity downloadEntity = Aria.download(this).getFirstDownloadEntity(loadUrl);
        if (downloadEntity == null || downloadEntity.getId() == -1L) {
            if (!loadUrl.equals(entity.getOriginalUrl())) {
                DownloadEntity originalTask = Aria.download(this).getFirstDownloadEntity(entity.getOriginalUrl());
                if (originalTask != null && originalTask.getId() != -1L) {
                    downloadEntity = originalTask;
                }
            }
        }
        if (downloadEntity == null || downloadEntity.getId() == -1L) {
            long taskId = Aria
                    .download(this)
                    .load(loadUrl)
                    .setFilePath(getDownloadFilePath(entity), true)
                    .m3u8VodOption(getM3U8VodOption(entity, session))
                    .create();
            entity.setTaskId(taskId);
        } else {
            entity.setTaskId(downloadEntity.getId());
            Aria
                    .download(this)
                    .load(downloadEntity.getId())
                    .m3u8VodOption(getM3U8VodOption(entity, session))
                    .resume();
        }
        entity.toFile();
    }

    private M3U8VodOption getM3U8VodOption(final VideoDownloadEntity entity, final Session session) {
        M3U8VodOption option = new M3U8VodOption();
        option.setVodTsUrlConvert(new IVodTsUrlConverter() {
            @Override
            public List<String> convert(String m3u8Url, List<String> tsUrls) {
                entity.setTsSize(tsUrls.size());
                List<String> newUrls = new ArrayList<String>();
                for (String it : tsUrls) {
                    try {
                        String tsUrl = HlsUrlResolver.resolve(m3u8Url, it);
                        newUrls.add(tsUrl);
                        Log.d(TAG, "convert ts: " + tsUrl);
                    } catch (HlsException e) {
                        Log.e(TAG, "Unable to resolve ts URI " + it, e);
                        newUrls.add(it);
                    }
                }
                if (entity.getRedirectUrl() == null || entity.getRedirectUrl().isEmpty()) {
                    entity.setRedirectUrl(m3u8Url);
                }
                entity.toFile();
                return newUrls;
            }
        });
        option.setBandWidthUrlConverter(new IBandWidthUrlConverter() {
            @Override
            public String convert(String bandWidthUrl) {
                try {
                    String base = entity.getOriginalUrl();
                    String redirectUrl = HlsUrlResolver.resolve(base, bandWidthUrl);
                    if (session.playlist != null && session.mediaUrl != null) {
                        redirectUrl = session.mediaUrl;
                    } else if (session.mediaUrl != null) {
                        redirectUrl = HlsUrlResolver.resolve(session.mediaUrl, bandWidthUrl);
                    }
                    Log.d(TAG, "convert bandwidth: " + redirectUrl);
                    entity.setRedirectUrl(redirectUrl);
                    entity.toFile();
                    return redirectUrl;
                } catch (HlsException e) {
                    Log.e(TAG, "Unable to resolve bandwidth URI " + bandWidthUrl, e);
                    return bandWidthUrl;
                }
            }
        });
        option.setKeyUrlConverter(new IKeyUrlConverter() {
            @Override
            public String convert(String keyUrl) {
                try {
                    String base = session.mediaUrl != null ? session.mediaUrl : entity.getOriginalUrl();
                    return HlsUrlResolver.resolve(base, keyUrl);
                } catch (HlsException e) {
                    Log.e(TAG, "Unable to resolve key URI " + keyUrl, e);
                    return keyUrl;
                }
            }
        });
        if (session.playlist != null) {
            // Wrapper already chose the media playlist. If Aria still sees a master
            // playlist, pin the highest BANDWIDTH that this wrapper selected.
            HlsPlaylist playlist = session.playlist;
            if (playlist.isMaster() && playlist.chosenVariant != null) {
                option.setBandWidth((int) playlist.chosenVariant.bandwidth);
            }
        }
        option.merge(false);
        option.setMaxTsQueueNum(4);
        return option;
    }

    private void downloadByteRangePlaylist(VideoDownloadEntity entity, Session session) throws HlsException {
        entity.setStatus(DOWNLOADING);
        entity.toFile();
        downloadCallback.postValue(entity);
        File dir = getDownloadPath(entity.getOriginalUrl());
        File segmentDir = new File(dir, ".segments");
        if (!segmentDir.exists()) {
            segmentDir.mkdirs();
        }
        List<HlsSegment> segments = session.playlist.segments;
        for (int i = 0; i < segments.size(); i++) {
            if (entity.getStatus() == PAUSE || entity.getStatus() == DELETE) {
                return;
            }
            HlsSegment segment = segments.get(i);
            File peer = new File(segmentDir, i + ".ts");
            if (!peer.exists() || peer.length() == 0) {
                HttpFetcher.downloadToFile(
                        segment.resolvedUri,
                        peer,
                        segment.byteRangeOffset,
                        segment.byteRangeLength
                );
            }
            session.peerPaths.put(i, peer.getAbsolutePath());
            decryptPeerIfNeeded(session, peer, i);
            entity.setCurrentSize(entity.getCurrentSize() + peer.length());
            entity.setFileSize(entity.getCurrentSize());
            entity.setCurrentProgress((i + 1) * 1.0 / segments.size());
            entity.toFile();
            downloadCallback.postValue(entity);
        }
        finishM3u8(entity, session);
    }

    public void stopTask(VideoDownloadEntity entity) {
        entity.setStatus(PAUSE);
        entity.toFile();
        downloadCallback.postValue(entity);
        if (entity.getTaskId() == -1L) {
            DownloadEntity downloadEntity = findAriaEntity(entity);
            if (downloadEntity != null) {
                entity.setTaskId(downloadEntity.getId());
            } else {
                entity.setTaskId(-1);
            }
        }
        if (entity.getTaskId() != -1L) {
            Aria.download(this).load(entity.getTaskId()).stop();
        }
        downloadList.remove(entity.getOriginalUrl());
    }

    private DownloadEntity findAriaEntity(VideoDownloadEntity entity) {
        DownloadEntity downloadEntity = Aria.download(this).getFirstDownloadEntity(entity.getOriginalUrl());
        if (downloadEntity != null) {
            return downloadEntity;
        }
        if (entity.getRedirectUrl() != null && !entity.getRedirectUrl().isEmpty()) {
            return Aria.download(this).getFirstDownloadEntity(entity.getRedirectUrl());
        }
        return null;
    }

    private VideoDownloadEntity findEntityByTaskKey(String key) {
        if (key == null) {
            return null;
        }
        VideoDownloadEntity entity = downloadList.get(key);
        if (entity != null) {
            return entity;
        }
        String original = ariaKeyToOriginal.get(key);
        if (original != null) {
            return downloadList.get(original);
        }
        for (VideoDownloadEntity candidate : downloadList.values()) {
            if (key.equals(candidate.getOriginalUrl()) || key.equals(candidate.getRedirectUrl())) {
                return candidate;
            }
        }
        return null;
    }

    private Session sessionFor(VideoDownloadEntity entity) {
        Session session = sessions.get(entity.getOriginalUrl());
        if (session != null) {
            return session;
        }
        session = new Session(entity.getOriginalUrl());
        sessions.put(entity.getOriginalUrl(), session);
        return session;
    }

    private void failEntity(VideoDownloadEntity entity, String message) {
        if (entity == null) {
            return;
        }
        Log.e(TAG, "download error: " + message);
        entity.setStatus(ERROR);
        entity.toFile();
        downloadCallback.postValue(entity);
    }

    @Download.onPre
    public void onPre(DownloadTask task) {
        Log.d(TAG, "onPre: ");
        if (task == null) {
            return;
        }
        VideoDownloadEntity entity = findEntityByTaskKey(task.getKey());
        if (entity == null) {
            task.stop();
            return;
        }
        entity.setStatus(PREPARE);
        entity.toFile();
        downloadCallback.postValue(entity);
    }

    @Download.onTaskRunning
    public void onTaskRunning(DownloadTask task) {
        Log.d(TAG, "onTaskRunning: ");
        if (task == null) {
            return;
        }
        VideoDownloadEntity entity = findEntityByTaskKey(task.getKey());
        if (entity == null) {
            task.stop();
            return;
        }
        boolean m3u8Video = isM3u8Url(entity.getOriginalUrl());
        if (!m3u8Video) {
            entity.setFileSize(task.getFileSize());
            entity.setCurrentSize(entity.getFileSize() * task.getPercent() / 100);
        }
        entity.setCurrentProgress(task.getPercent() / 100.0);
        entity.setCurrentSpeed(Utils.formatFileSize(task.getSpeed() * 1.0));
        entity.setStatus(DOWNLOADING);
        entity.toFile();
        downloadCallback.postValue(entity);
    }

    @Download.onTaskStop
    public void onTaskStop(DownloadTask task) {
        Log.d(TAG, "onTaskStop: ");
        if (task == null) {
            return;
        }
        VideoDownloadEntity entity = findEntityByTaskKey(task.getKey());
        if (entity == null) {
            return;
        }
        boolean m3u8Video = isM3u8Url(entity.getOriginalUrl());
        if (!m3u8Video) {
            entity.setFileSize(task.getFileSize());
            entity.setCurrentSize(entity.getFileSize() * task.getPercent() / 100);
        }
        entity.setCurrentSpeed(Utils.formatFileSize(task.getSpeed() * 1.0));
        entity.setStatus(PAUSE);
        entity.toFile();
        downloadCallback.postValue(entity);
        downloadList.remove(entity.getOriginalUrl());
    }

    @Download.onTaskFail
    public void onTaskFail(DownloadTask task) {
        Log.d(TAG, "onTaskFail: ");
        if (task == null) {
            failEntity(null, "task is null");
            return;
        }
        VideoDownloadEntity entity = findEntityByTaskKey(task.getKey());
        if (entity != null) {
            entity.setStatus(ERROR);
            entity.toFile();
            downloadCallback.postValue(entity);
        }
    }

    @Download.onTaskComplete
    public void onTaskComplete(final DownloadTask task) {
        Log.d(TAG, "onTaskComplete: ");
        if (task == null) {
            return;
        }
        final VideoDownloadEntity entity = findEntityByTaskKey(task.getKey());
        if (entity == null) {
            return;
        }
        if (!isM3u8Url(entity.getOriginalUrl())) {
            entity.setFileSize(task.getFileSize());
            entity.setCurrentSize(entity.getFileSize());
            entity.setCurrentProgress(1.0);
            entity.setCurrentSpeed(Utils.formatFileSize(task.getSpeed() * 1.0));
            entity.setStatus(COMPLETE);
            entity.toFile();
            downloadCallback.postValue(entity);
            return;
        }
        Thread finisher = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Session session = sessionFor(entity);
                    if (session.playlist == null) {
                        inspectPlaylist(entity);
                        session = sessionFor(entity);
                    }
                    finishM3u8(entity, session);
                } catch (Exception e) {
                    Log.e(TAG, "m3u8 finish failed", e);
                    failEntity(entity, e.getMessage());
                }
            }
        }, "m3u8-finish");
        finisher.start();
    }

    @M3U8.onPeerComplete
    public void onPeerComplete(String m3u8Url, String peerPath, int peerIndex) {
        VideoDownloadEntity entity = findEntityByTaskKey(m3u8Url);
        File tsFile = new File(peerPath);
        if (entity == null) {
            return;
        }
        Session session = sessionFor(entity);
        session.peerPaths.put(peerIndex, peerPath);
        try {
            if (session.playlist == null) {
                inspectPlaylist(entity);
                session = sessionFor(entity);
            }
            decryptPeerIfNeeded(session, tsFile, peerIndex);
        } catch (Exception e) {
            Log.e(TAG, "decrypt failed for peer " + peerIndex, e);
            failEntity(entity, e.getMessage());
            if (entity.getTaskId() != -1L) {
                Aria.download(this).load(entity.getTaskId()).stop();
            }
            return;
        }
        entity.setFileSize(entity.getFileSize() + tsFile.length());
        entity.setCurrentSize(entity.getCurrentSize() + tsFile.length());
        entity.toFile();
    }

    private void decryptPeerIfNeeded(Session session, File peerFile, int peerIndex) throws HlsException {
        if (session.playlist == null || peerIndex < 0 || peerIndex >= session.playlist.segments.size()) {
            return;
        }
        HlsSegment segment = session.playlist.segments.get(peerIndex);
        if (!segment.isEncrypted()) {
            return;
        }
        File marker = new File(peerFile.getAbsolutePath() + ".decrypted");
        if (marker.exists()) {
            return;
        }
        byte[] key = keyBytes(session, segment);
        byte[] iv = Aes128Decryptor.ivForSegment(segment);
        try {
            Aes128Decryptor.decryptFile(peerFile, key, iv);
        } catch (HlsException e) {
            byte[] data = readSmallHeader(peerFile);
            if (Aes128Decryptor.looksLikePlainMedia(data)) {
                writeMarker(marker);
                return;
            }
            throw e;
        }
        writeMarker(marker);
    }

    private byte[] keyBytes(Session session, HlsSegment segment) throws HlsException {
        HlsKey key = segment.key;
        if (key == null || key.uri == null) {
            throw new HlsException("AES-128 segment is missing a key URI");
        }
        String resolved = HlsUrlResolver.resolve(session.mediaUrl, key.uri);
        byte[] cached = session.keys.get(resolved);
        if (cached != null) {
            return cached;
        }
        byte[] downloaded = HttpFetcher.get(resolved).body;
        if (downloaded == null || downloaded.length != 16) {
            throw new HlsException("AES-128 key must be 16 bytes: " + resolved);
        }
        session.keys.put(resolved, downloaded);
        return downloaded;
    }

    private void finishM3u8(VideoDownloadEntity entity, Session session) throws HlsException {
        if (session.finishing) {
            return;
        }
        session.finishing = true;
        try {
            if (session.playlist == null) {
                inspectPlaylist(entity);
                session = sessionFor(entity);
            }
            List<HlsSegment> segments = session.playlist.segments;
            List<File> parts = new ArrayList<File>();
            String lastMap = null;
            File dir = getDownloadPath(entity.getOriginalUrl());
            for (int i = 0; i < segments.size(); i++) {
                HlsSegment segment = segments.get(i);
                if (segment.resolvedMapUri != null && !segment.resolvedMapUri.equals(lastMap)) {
                    File mapFile = new File(dir, "init-" + Math.abs(segment.resolvedMapUri.hashCode()) + ".mp4");
                    if (!mapFile.exists() || mapFile.length() == 0) {
                        HttpFetcher.downloadToFile(
                                segment.resolvedMapUri,
                                mapFile,
                                segment.mapByteRangeOffset,
                                segment.mapByteRangeLength
                        );
                    }
                    if (segment.isEncrypted()) {
                        decryptMapIfNeeded(session, mapFile, segment);
                    }
                    parts.add(mapFile);
                    lastMap = segment.resolvedMapUri;
                }
                File peer = locatePeerFile(entity, session, i);
                decryptPeerIfNeeded(session, peer, i);
                parts.add(peer);
            }
            File output = new File(getDownloadFilePath(entity));
            SegmentMerger.merge(parts, output);
            entity.setFileSize(output.length());
            entity.setCurrentSize(output.length());
            entity.setCurrentProgress(1.0);
            entity.setStatus(COMPLETE);
            entity.toFile();
            downloadCallback.postValue(entity);
        } finally {
            session.finishing = false;
        }
    }

    private void decryptMapIfNeeded(Session session, File mapFile, HlsSegment segment) throws HlsException {
        File marker = new File(mapFile.getAbsolutePath() + ".decrypted");
        if (marker.exists()) {
            return;
        }
        byte[] header = readSmallHeader(mapFile);
        if (Aes128Decryptor.looksLikePlainMedia(header)) {
            writeMarker(marker);
            return;
        }
        byte[] key = keyBytes(session, segment);
        byte[] iv = Aes128Decryptor.ivForSegment(segment);
        Aes128Decryptor.decryptFile(mapFile, key, iv);
        writeMarker(marker);
    }

    private File locatePeerFile(VideoDownloadEntity entity, Session session, int index) throws HlsException {
        String recorded = session.peerPaths.get(index);
        if (recorded != null) {
            File file = new File(recorded);
            if (file.exists()) {
                return file;
            }
        }
        File output = new File(getDownloadFilePath(entity));
        File cacheDir = new File(output.getParentFile(), "." + output.getName() + "_0");
        File candidate = new File(cacheDir, index + ".ts");
        if (candidate.exists()) {
            return candidate;
        }
        File local = new File(new File(getDownloadPath(entity.getOriginalUrl()), ".segments"), index + ".ts");
        if (local.exists()) {
            return local;
        }
        throw new HlsException("Missing segment file for index " + index);
    }

    private static byte[] readSmallHeader(File file) {
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(file);
            byte[] header = new byte[16];
            int read = in.read(header);
            if (read <= 0) {
                return new byte[0];
            }
            if (read == header.length) {
                return header;
            }
            byte[] truncated = new byte[read];
            System.arraycopy(header, 0, truncated, 0, read);
            return truncated;
        } catch (Exception e) {
            return new byte[0];
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static void writeMarker(File marker) {
        java.io.FileOutputStream out = null;
        try {
            out = new java.io.FileOutputStream(marker);
            out.write(1);
        } catch (Exception ignored) {
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
