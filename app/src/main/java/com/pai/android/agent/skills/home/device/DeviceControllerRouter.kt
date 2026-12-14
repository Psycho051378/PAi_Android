package com.pai.android.agent.skills.home.device

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Роутер, который по протоколу устройства возвращает подходящий контроллер.
 * Контроллеры регистрируются в мапе при создании.
 */
@Singleton
class DeviceControllerRouter @Inject constructor(
    private val wizController: WizController,
    private val yeelightController: YeelightController,
    val miioController: MiioController,
    private val shellyController: ShellyController,
    private val tasmotaController: TasmotaController,
    private val genericHttpController: GenericHttpController,
    private val tpLinkKasaController: TpLinkKasaController,
    private val yandexController: com.pai.android.agent.skills.home.yandex.YandexController,
    private val mqttController: MqttController
) {
    private val controllers: Map<String, DeviceController> = mapOf(
        "WIZ" to wizController,
        "YEELIGHT" to yeelightController,
        "MIIO" to miioController,
        "ROBOROCK" to miioController,
        "SHELLY" to shellyController,
        "TASMOTA" to tasmotaController,
        "GENERIC_HTTP" to genericHttpController,
        "WLED" to genericHttpController,
        "TPLINK_KASA" to tpLinkKasaController,
        "YANDEX" to yandexController,
        "MQTT" to mqttController
    )

    /**
     * Получить контроллер для указанного протокола.
     *
     * Если у IP есть явная MQTT-привязка, она имеет приоритет: пользователь
     * сам сказал, что этим устройством надо управлять через MQTT, даже если
     * сканер определил другой протокол.
     *
     * @return контроллер или null, если протокол не поддерживается
     */
    fun getController(protocol: String, ip: String? = null): DeviceController? {
        if (!ip.isNullOrBlank() && mqttController.hasBinding(ip)) return mqttController
        return controllers[protocol.uppercase()]
    }

    /** Есть ли для IP явная MQTT-привязка. */
    fun hasMqttBinding(ip: String): Boolean = mqttController.hasBinding(ip)

    /**
     * Список поддерживаемых протоколов.
     */
    fun getSupportedProtocols(): Set<String> = controllers.keys

    /**
     * Проверить, поддерживается ли протокол.
     */
    fun supports(protocol: String): Boolean = controllers.containsKey(protocol.uppercase())
}
