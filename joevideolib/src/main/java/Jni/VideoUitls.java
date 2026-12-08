package Jni;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import androidx.annotation.WorkerThread;



/**
 * 同步读取媒体时长与音频通道数；可能访问网络或磁盘，调用方必须使用后台线程。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 13:59
 *
 * @author qfmeng6@163.com
 */
public class VideoUitls {

	/**
	 * 静态媒体信息工具，不暴露实例。
	 */
	private VideoUitls() {
	}

    /**
     * 同步读取首个视频轨道的时长，没有视频时回退到首个音轨。
     * 所有返回和异常路径均释放提取器；此查询可能访问网络或磁盘。
     * @param url 媒体文件路径或提取器支持的 URL
     * @return 时长，单位微秒；无法读取或缺少时长时返回 0
     */
    @WorkerThread
	public static long getDuration(String url) {
		MediaExtractor mediaExtractor = null;
		try {
			mediaExtractor = new MediaExtractor();
			mediaExtractor.setDataSource(url);
			int videoExt = TrackUtils.selectVideoTrack(mediaExtractor);
			if (videoExt == -1) {
				videoExt = TrackUtils.selectAudioTrack(mediaExtractor);
				if (videoExt == -1) {
					return 0;
				}
			}
			MediaFormat mediaFormat = mediaExtractor.getTrackFormat(videoExt);
			long res = mediaFormat.containsKey(MediaFormat.KEY_DURATION) ? mediaFormat.getLong(MediaFormat.KEY_DURATION) : 0;//时长
			return res;
		} catch (Exception e) {
			return 0;
		} finally {
			if (mediaExtractor != null) {
				mediaExtractor.release();
			}
		}
	}

    /**
     * 同步查询首个音轨的通道数，不是音轨条数；调用方需使用后台线程。
     * @param url 媒体文件路径或提取器支持的 URL
     * @return 通道数；无音轨或读取失败时为 0，音轨未声明通道数时为 1
     */
    @WorkerThread
	public static int getChannelCount(String url) {
		MediaExtractor mediaExtractor = null;
		try {
			mediaExtractor = new MediaExtractor();
			mediaExtractor.setDataSource(url);
			int audioExt = TrackUtils.selectAudioTrack(mediaExtractor);
			if (audioExt == -1) {
				return 0;
			}
			MediaFormat mediaFormat = mediaExtractor.getTrackFormat(audioExt);
			int channel = mediaFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? mediaFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
			return channel;
		} catch (Exception e) {
			return 0;
		} finally {
			if (mediaExtractor != null) {
				mediaExtractor.release();
			}
		}
	}
}
