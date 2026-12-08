package VideoHandle;



/**
 * 编辑任务的工作线程回调；更新界面时需要切回主线程并检查组件生命周期。
 *
 * <p>Copyright (C), 1999-2023
 * <p>创建时间：2025/11/22 14:03
 *
 * @author qfmeng6@163.com
 */
public interface OnEditorListener {
	/**
	 * 任务成功终态；队列先尝试清理临时资源，再发送进度 1 并调用本方法。
	 */
	void onSuccess();

	/**
	 * 已接受任务的准备、加载或执行失败终态；本接口不携带异常详情。
	 * 回调在工作线程执行，后续任务仍会继续调度。
	 */
	void onFailure();

	/**
	 * 接收归一化进度，范围为 0～1；成功终态为 1。
	 * 未知输出时长时可能没有中间进度，不应依赖固定回调次数。
	 */
	void onProgress(float progress);
}
