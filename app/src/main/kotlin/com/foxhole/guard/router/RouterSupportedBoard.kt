package com.foxhole.guard.router

internal enum class RouterSupportedBoard(
    val boardName: String,
    val model: String,
    val ramMb: Int,
    val flashMb: Int,
    val firmware: String,
    val storage: RouterStorageMode,
) {
    WR3000("cudy,wr3000-v1", "Cudy WR3000 v1", 256, 16, "25.12.5", RouterStorageMode.RAM),
    WR3000S("cudy,wr3000s-v1", "Cudy WR3000S v1", 256, 128, "25.12.6", RouterStorageMode.FLASH);

    val inventoryFile: String get() = "stock-factory-" + boardName.replace(',', '-') + ".json"

    fun matches(system: RouterSystemInspection): Boolean =
        system.boardName == boardName && system.openWrtVersion == firmware &&
            system.platform.target == "mediatek/filogic" && system.platform.architecture == "aarch64_cortex-a53"
}
