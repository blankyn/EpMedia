package Jni;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.Log;

/**
 * 按 MIME 类型查找首个音视频轨道，不改变轨道选择，也不接管提取器的释放。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 13:58
 *
 * @author qfmeng6@163.com
 */
public class TrackUtils {

	/**
	 * 仅提供静态轨道查询，不需要实例化。
	 */
	private TrackUtils() {
	}

	private static final String TAG = "TrackUtils";

	/**
	 * 查找首个 video/ MIME 轨道，仅返回索引，不调用 selectTrack。
	 * @param extractor 已设置数据源的提取器，由调用方负责释放
	 * @return 视频轨道索引，不存在时返回 -1
	 */
	public static int selectVideoTrack(MediaExtractor extractor) {
		int numTracks = extractor.getTrackCount();
		for (int i = 0; i < numTracks; i++) {
			MediaFormat format = extractor.getTrackFormat(i);
			String mime = format.getString(MediaFormat.KEY_MIME);
			if (mime.startsWith("video/")) {
				Log.d(TAG, "Extractor selected track " + i + " (" + mime + "): " + format);
				return i;
			}
		}
		return -1;
	}

	/**
	 * 查找首个 audio/ MIME 轨道，仅返回索引，不改变提取器状态。
	 * @param extractor 已设置数据源的提取器，由调用方负责释放
	 * @return 音频轨道索引，不存在时返回 -1
	 */
	public static int selectAudioTrack(MediaExtractor extractor) {
		int numTracks = extractor.getTrackCount();
		for (int i = 0; i < numTracks; i++) {
			MediaFormat format = extractor.getTrackFormat(i);
			String mime = format.getString(MediaFormat.KEY_MIME);
			if (mime.startsWith("audio/")) {
				Log.d(TAG, "Extractor selected track " + i + " (" + mime + "): " + format);
				return i;
			}
		}
		return -1;
	}
}
