package com.harold.tvremote

enum class IrSetupStep {
    CATEGORY,
    BRAND,
    TEST_TEMPLATE
}

data class IrSetupUiState(
    val step: IrSetupStep = IrSetupStep.CATEGORY,
    val category: ApplianceCategory = ApplianceCategory.TV,
    val brandSearch: String = "",
    val selectedBrandGroup: String? = null,
    val templateIndex: Int = 0,
    val templates: List<IrProfile> = emptyList()
)

object IrSetupReducer {

    fun selectCategory(state: IrSetupUiState, category: ApplianceCategory): IrSetupUiState =
        state.copy(
            step = IrSetupStep.BRAND,
            category = category,
            brandSearch = "",
            selectedBrandGroup = null,
            templateIndex = 0,
            templates = emptyList()
        )

    fun updateBrandSearch(state: IrSetupUiState, query: String): IrSetupUiState =
        state.copy(brandSearch = query)

    fun filteredBrands(state: IrSetupUiState): List<Pair<String, List<IrProfile>>> {
        val groups = IrDatabase.brandGroupsFor(state.category)
        val q = state.brandSearch.trim()
        if (q.isEmpty()) return groups
        return groups.filter { (brandGroup, _) ->
            brandGroup.contains(q, ignoreCase = true)
        }
    }

    fun selectBrand(state: IrSetupUiState, brandGroup: String): IrSetupUiState {
        val matching = IrDatabase.brandGroupsFor(state.category)
            .firstOrNull { it.first == brandGroup }
            ?.second
            .orEmpty()
        return state.copy(
            step = IrSetupStep.TEST_TEMPLATE,
            selectedBrandGroup = brandGroup,
            templateIndex = 0,
            templates = matching
        )
    }

    fun stepTemplate(state: IrSetupUiState, delta: Int): IrSetupUiState {
        val size = state.templates.size
        if (size == 0) return state
        val wrapped = ((state.templateIndex + delta) % size + size) % size
        return state.copy(templateIndex = wrapped)
    }

    fun goBack(state: IrSetupUiState): IrSetupUiState? = when (state.step) {
        IrSetupStep.TEST_TEMPLATE -> state.copy(step = IrSetupStep.BRAND)
        IrSetupStep.BRAND -> state.copy(step = IrSetupStep.CATEGORY)
        IrSetupStep.CATEGORY -> null
    }

    fun currentTemplate(state: IrSetupUiState): IrProfile? =
        state.templates.getOrNull(state.templateIndex)

    fun progressLabel(state: IrSetupUiState): String {
        if (state.templates.isEmpty()) return "No templates available"
        return "Template ${state.templateIndex + 1} / ${state.templates.size}"
    }
}

object IrSetupHelpers {

    private val statefulTestActions = setOf(
        IrAction.POWER,
        IrAction.AC_POWER_TOGGLE,
        IrAction.AC_TEMP_UP,
        IrAction.AC_TEMP_DOWN,
        IrAction.AC_MODE,
        IrAction.AC_FAN
    )

    fun testActionsFor(category: ApplianceCategory): List<IrAction> = when (category) {
        ApplianceCategory.TV,
        ApplianceCategory.SET_TOP_BOX -> listOf(
            IrAction.POWER,
            IrAction.VOL_UP,
            IrAction.VOL_DOWN,
            IrAction.MUTE,
            IrAction.OK,
            IrAction.BACK,
            IrAction.HOME
        )
        ApplianceCategory.AIR_CONDITIONER -> listOf(
            IrAction.AC_POWER_TOGGLE,
            IrAction.AC_TEMP_UP,
            IrAction.AC_SWING
        )
        ApplianceCategory.FAN -> listOf(
            IrAction.FAN_POWER,
            IrAction.FAN_SPEED,
            IrAction.FAN_OSCILLATE
        )
        ApplianceCategory.AUDIO -> listOf(
            IrAction.POWER,
            IrAction.VOL_UP,
            IrAction.VOL_DOWN,
            IrAction.MUTE
        )
        ApplianceCategory.PROJECTOR -> listOf(
            IrAction.POWER,
            IrAction.SOURCE,
            IrAction.UP,
            IrAction.OK
        )
        ApplianceCategory.STREAMING -> listOf(
            IrAction.POWER,
            IrAction.HOME,
            IrAction.OK,
            IrAction.BACK
        )
        ApplianceCategory.DVD_BLURAY -> listOf(
            IrAction.POWER,
            IrAction.PLAY,
            IrAction.PAUSE,
            IrAction.STOP
        )
        ApplianceCategory.LED_LIGHTING -> listOf(
            IrAction.POWER,
            IrAction.BRIGHTNESS_UP,
            IrAction.BRIGHTNESS_DOWN,
            IrAction.LED_MODE
        )
    }

    fun encodeTestAction(profile: IrProfile, action: IrAction): IrSignal? {
        if (profile.usesStatefulAc && action in statefulTestActions) {
            val tempC = if (action == IrAction.AC_TEMP_UP) 25 else AC_TEMP_DEFAULT
            return IrProtocol.buildAcStateSignal(
                profileId = profile.id,
                powerOn = true,
                tempC = tempC,
                mode = AcMode.COOL,
                fanSpeed = AcFanSpeed.AUTO
            )
        }
        val spec = profile.actions[action] ?: return null
        return IrProtocol.encode(spec)
    }

    fun presetRemoteId(profileId: String): String = "preset_$profileId"

    fun buildCustomIrRemoteForProfile(
        profile: IrProfile,
        customName: String? = null
    ): CustomIrRemote {
        val cleanName = customName?.trim()?.takeIf { it.isNotEmpty() } ?: profile.brand
        val remoteId = presetRemoteId(profile.id)
        val buttons = mutableListOf<CustomIrButton>()

        if (profile.usesStatefulAc) {
            val presets = listOf(
                Triple("Power On", true to AC_TEMP_DEFAULT, CustomIrButtonRole.POWER),
                Triple("Power Off", false to AC_TEMP_DEFAULT, CustomIrButtonRole.POWER),
                Triple("Cool 22°C", true to 22, CustomIrButtonRole.CUSTOM),
                Triple("Cool 24°C", true to 24, CustomIrButtonRole.CUSTOM),
                Triple("Cool 26°C", true to 26, CustomIrButtonRole.CUSTOM)
            )
            presets.forEachIndexed { idx, (label, powerTemp, role) ->
                val sig = IrProtocol.buildAcStateSignal(
                    profileId = profile.id,
                    powerOn = powerTemp.first,
                    tempC = powerTemp.second,
                    mode = AcMode.COOL,
                    fanSpeed = AcFanSpeed.AUTO
                )
                buttons.add(
                    CustomIrButton(
                        id = "${remoteId}_ac_$idx",
                        label = label,
                        frequencyHz = sig.frequencyHz,
                        pattern = sig.pattern,
                        role = role
                    )
                )
            }
            listOf(IrAction.AC_SWING, IrAction.AC_TIMER).forEach { action ->
                profile.actions[action]?.let { spec ->
                    val sig = IrProtocol.encode(spec)
                    buttons.add(
                        CustomIrButton(
                            id = "${remoteId}_${action.name.lowercase()}",
                            label = action.label,
                            frequencyHz = sig.frequencyHz,
                            pattern = sig.pattern,
                            role = CustomIrButtonRole.CUSTOM
                        )
                    )
                }
            }
        } else {
            profile.actions.forEach { (action, spec) ->
                val sig = IrProtocol.encode(spec)
                buttons.add(
                    CustomIrButton(
                        id = "${remoteId}_${action.name.lowercase()}",
                        label = action.label,
                        frequencyHz = sig.frequencyHz,
                        pattern = sig.pattern,
                        role = roleForAction(action)
                    )
                )
            }
        }

        return CustomIrRemote(
            id = remoteId,
            name = cleanName,
            applianceType = profile.category.label,
            columns = if (profile.category == ApplianceCategory.AIR_CONDITIONER) 2 else 3,
            buttons = buttons
        )
    }

    private fun roleForAction(action: IrAction): CustomIrButtonRole = when (action) {
        IrAction.POWER,
        IrAction.AC_POWER_TOGGLE,
        IrAction.FAN_POWER -> CustomIrButtonRole.POWER
        IrAction.UP,
        IrAction.DOWN,
        IrAction.LEFT,
        IrAction.RIGHT,
        IrAction.OK,
        IrAction.BACK,
        IrAction.HOME,
        IrAction.MENU -> CustomIrButtonRole.NAV
        IrAction.VOL_UP,
        IrAction.VOL_DOWN,
        IrAction.MUTE -> CustomIrButtonRole.VOLUME
        IrAction.CH_UP,
        IrAction.CH_DOWN -> CustomIrButtonRole.CHANNEL
        IrAction.PLAY,
        IrAction.PAUSE,
        IrAction.STOP,
        IrAction.PREV,
        IrAction.NEXT,
        IrAction.EJECT,
        IrAction.REWIND,
        IrAction.FAST_FORWARD -> CustomIrButtonRole.MEDIA
        else -> CustomIrButtonRole.CUSTOM
    }
}
