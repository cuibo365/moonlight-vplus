package com.easytier.jni

/** Authenticated direct streaming without a TUN, with independent native instances. */
internal object StrictEasyTierJNI {
    const val LIBRARY = "libeasytier_ffi.so"

    init {
        System.loadLibrary("easytier_ffi")
    }

    external fun strictDataVersion(): Int
    external fun runNetworkInstance(config: String): Int
    external fun deleteNetworkInstance(instanceName: String): Int
    /** 运行期改配置（JSON 编码的 InstanceConfigPatch），port_forward 热增删走这里。 */
    external fun patchNetworkInstance(instanceName: String, patchJson: String): Int
    /**
     * 运行期追加 `[[port_forward]]`，不重建实例。
     * `forwardsJson` = `[{"proto":"tcp","bind_addr":"127.0.0.3:47989","dst_addr":"10.144.0.2:47989"}]`。
     */
    external fun patchPortForwards(instanceName: String, forwardsJson: String): Int
    external fun collectNetworkInfos(maxLength: Int): String?
    external fun listInstances(maxLength: Int): String?
}
