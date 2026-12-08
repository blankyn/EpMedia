package Jni;

import android.util.Log;

import java.io.File;
import java.io.BufferedWriter;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.IOException;
import java.util.List;



/**
 * Copyright (C), 1999-2023
 * <p>
 * @author qfmeng6@163.com
 * @date 2025/11/22 13:58
 * <p>
 * @description:
 * <p>
 * @version:
 * @revise:
 *
 */
public class FileUtils {

	/**
	 * 此类用于生成合并视频所需要的文档
	 * @param strcontent 视频路径集合
	 * @param filePath 生成的地址
	 * @param fileName 生成的文件名
	 */
	public static void writeTxtToFile(List<String> strcontent, String filePath, String fileName) {
		try {
			writeConcatFile(strcontent, new File(filePath, fileName));
		} catch (IOException e) {
			throw new IllegalStateException("Unable to write concat file", e);
		}
	}

    /** Writes one quoted FFmpeg concat token per path, with explicit UTF-8 encoding. */
    public static void writeConcatFile(List<String> paths, File file) throws IOException {
        // Validate before truncating an existing file.
        for (String path : paths) {
            if (path == null || path.indexOf('\n') >= 0 || path.indexOf('\r') >= 0
                    || path.indexOf('\0') >= 0) {
                throw new IOException("Invalid concat path");
            }
        }
        File parent = file.getAbsoluteFile().getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Unable to create concat directory: " + parent);
        }
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file), "UTF-8"))) {
            for (String path : paths) {
                writer.write("file '");
                writer.write(path.replace("'", "'\\''"));
                writer.write("'\n");
            }
        }
    }

	//创建路径
	public static File makeFilePath(String filePath, String fileName) {
		File file = null;
		makeRootDirectory(filePath);
		try {
			file = new File(filePath + fileName);
			if (!file.exists()) {
				file.createNewFile();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
		return file;
	}

	//创建文件夹
	public static void makeRootDirectory(String filePath) {
		File file = null;
		try {
			file = new File(filePath);
			if (!file.exists()) {
				file.mkdir();
			}
		} catch (Exception e) {
			Log.i("error:", e + "");
		}
	}
}
