package com.goodcontent.timedexpeditions.data

import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.mojang.logging.LogUtils
import com.goodcontent.timedexpeditions.MOD_ID
import com.goodcontent.timedexpeditions.ObeliskConstants
import com.goodcontent.timedexpeditions.worldgen.FontSelector
import net.minecraftforge.fml.ModList
import net.minecraftforge.fml.loading.FMLPaths
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.random.Random

object ObeliskDataManager {
    private val repository by lazy {
        FontCatalogRepository(FMLPaths.CONFIGDIR.get().resolve(MOD_ID),
            { namespace -> namespace in setOf("minecraft", "forge", MOD_ID) || ModList.get().isLoaded(namespace) },
            { path -> javaClass.classLoader.getResourceAsStream(path) })
    }

    fun ensureLoaded() { repository.snapshot() }
    fun reload() { repository.reload() }
    fun allDimensionDrinks(): Collection<ObeliskDefinition> = repository.snapshot().fonts.values
    fun getObelisk(id: String): ObeliskDefinition? = repository.snapshot().fonts[id]
    fun enabledDimensionDrinks(): List<ObeliskDefinition> = allDimensionDrinks().filter { it.enabled }
    fun pickRandomObelisk(random: Random = Random.Default): ObeliskDefinition? = FontSelector.select(enabledDimensionDrinks(), random)
    fun getRewardTable(id: String?): RewardTableDefinition? = id?.let { repository.snapshot().rewards[it] }
    internal fun rewardForFont(id: String): RewardTableDefinition? = repository.snapshot().rewardForFont(id)
    fun getWorldgenFamily(id: String?): WorldgenFamilyDefinition? = id?.let { repository.snapshot().families[it] }
    fun configRootPath(): Path = repository.configRoot
    fun definitionsPath(): Path = repository.definitionsDir
    fun rewardsPath(): Path = repository.rewardsDir
    fun worldgenFamiliesPath(): Path = repository.worldgenFamiliesDir
}

internal data class FontCatalog(
    val fonts: Map<String, ObeliskDefinition>, val rewards: Map<String, RewardTableDefinition>,
    val families: Map<String, WorldgenFamilyDefinition>
) {
    fun rewardForFont(id: String): RewardTableDefinition? = rewards[fonts[id]?.rewardTableId ?: "default"]
}

/** Publish the completed sibling file atomically without overwriting a concurrent writer. */
internal fun installDefaultIfAbsent(target: Path, write: (OutputStream) -> Unit) {
    val temporary = Files.createTempFile(target.parent, ".${target.fileName}.", ".tmp")
    try {
        Files.newOutputStream(temporary).use(write)
        try {
            // An atomic rename can replace the target on POSIX despite omitting REPLACE_EXISTING.
            Files.createLink(target, temporary)
        } catch (_: FileAlreadyExistsException) {
            // An operator or concurrent initialization already installed this name.
        }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

internal class FontCatalogRepository(
    val configRoot: Path,
    private val namespaceAvailable: (String) -> Boolean,
    private val bundledResource: (String) -> InputStream? = { null }
) {
    private val logger = LogUtils.getLogger()
    private val gson = GsonBuilder().setPrettyPrinting().create()

    val definitionsDir: Path = configRoot.resolve("fonts")
    val rewardsDir: Path = configRoot.resolve("rewards")
    val worldgenFamiliesDir: Path = configRoot.resolve("site_families")

    @Volatile private var current: FontCatalog? = null

    fun snapshot(): FontCatalog = current ?: synchronized(this) { current ?: reload() }

    /** An invalid startup fails with its exact file. A rejected reload never replaces current. */
    @Synchronized
    fun reload(): FontCatalog {
        copyDefaultsIfMissing()
        FontDefinitionMigrations.migrateLegacyPassiveChargeDefaults(configRoot)
        val obeliskDefinitions = loadDirectory(definitionsDir, ObeliskDefinition::class.java, ::normalizeObeliskDefinition)
            .associateBy { it.id }
        val rewardTables = loadDirectory(rewardsDir, RewardTableDefinition::class.java, ::normalizeRewardTable)
            .associateBy { it.id }
        val worldgenFamilies = loadDirectory(worldgenFamiliesDir, WorldgenFamilyDefinition::class.java, ::normalizeWorldgenFamily)
            .associateBy { it.id }
        val eligible = FontSelector.eligible(obeliskDefinitions.values)
        obeliskDefinitions.values
            .filter { it.enabled && (!it.worldgenWeight.isFinite() || it.worldgenWeight <= 0.0) }
            .sortedBy(ObeliskDefinition::id)
            .forEach { logger.warn("Excluding enabled font definition {} from worldgen because weight {} is not positive and finite", it.id, it.worldgenWeight) }
        logger.info(
            "Loaded {} font definitions, {} reward tables, and {} site families",
            obeliskDefinitions.size,
            rewardTables.size,
            worldgenFamilies.size
        )
        logger.info(
            "Effective worldgen fonts: {}",
            FontSelector.normalizedWeights(eligible).entries.joinToString { "${it.key}=${it.value}" }.ifEmpty { "none" }
        )
        return FontCatalog(java.util.Collections.unmodifiableMap(obeliskDefinitions),
            java.util.Collections.unmodifiableMap(rewardTables), java.util.Collections.unmodifiableMap(worldgenFamilies))
            .also { current = it }
    }

    private fun normalizeObeliskDefinition(definition: ObeliskDefinition): ObeliskDefinition? {
        val id = requireNotNull(stringOrNull(definition.id)) { "missing font id" }
        listOf("coordinateScale" to definition.coordinateScale, "worldgenWeight" to definition.worldgenWeight,
            "maxCharge" to definition.maxCharge, "startChargeCost" to definition.startChargeCost,
            "joinChargeCost" to definition.joinChargeCost, "passiveChargePerTick" to definition.passiveChargePerTick,
            "runBaseChargePerSecond" to definition.runBaseChargePerSecond,
            "runPlayerChargePerSecond" to definition.runPlayerChargePerSecond).forEach { (field, value) ->
            require(value == null || value.isFinite()) { "font '$id': $field must be finite" }
        }
        if (RetiredFontDefinitions.isRetired(id, definition.targetDimension, definition.instanceTemplateId)) {
            logger.info("Skipping retired font definition {} (Ratlantis access has been removed)", id)
            return null
        }
        val requiredNamespace = stringOrNull(definition.requiredNamespace)
        if (requiredNamespace != null && !namespaceAvailable(requiredNamespace)) {
            logger.info("Skipping font definition {} because required namespace {} is unavailable", id, requiredNamespace)
            return null
        }
        val targetDimension = stringOrNull(definition.targetDimension)
            ?: stringOrNull(definition.instanceTemplateId)
            ?: id
        return definition.copy(
            id = id,
            displayName = stringOrNull(definition.displayName) ?: id.replaceFirstChar { it.uppercase() },
            instanceTemplateId = targetDimension,
            targetDimension = targetDimension,
            coordinateScale = CanonicalTargetResolver.coordinateScale(definition).coerceAtLeast(0.0),
            spawnSearchRadius = definition.spawnSearchRadius?.coerceIn(0, 128) ?: 16,
            runRadius = definition.runRadius?.coerceIn(16, 512) ?: 96,
            maxCharge = definition.maxCharge?.coerceIn(1.0, 1_000_000.0) ?: 15_000.0,
            startChargeCost = definition.startChargeCost?.coerceAtLeast(0.0) ?: 600.0,
            joinChargeCost = definition.joinChargeCost?.coerceAtLeast(0.0) ?: 0.0,
            passiveChargePerTick = definition.passiveChargePerTick?.coerceAtLeast(0.0)
                ?: ObeliskConstants.PASSIVE_CHARGE_PER_TICK,
            runBaseChargePerSecond = definition.runBaseChargePerSecond?.coerceAtLeast(0.0) ?: 80.0,
            runPlayerChargePerSecond = definition.runPlayerChargePerSecond?.coerceAtLeast(0.0) ?: 40.0,
            requiredNamespace = requiredNamespace,
            worldgenFamilyId = stringOrNull(definition.worldgenFamilyId) ?: "altar",
            salienceAspects = (definition.salienceAspects ?: emptyList())
                .mapNotNull { stringOrNull(it)?.lowercase() }
                .filter { it in SALIENCE_ASPECTS }
                .distinct(),
            rewardTableId = stringOrNull(definition.rewardTableId) ?: "default",
            cultivationPalette = (definition.cultivationPalette ?: definition.graveyardPalette)?.let { palette ->
                palette.copy(
                    pathBlocks = sanitizeIdList(palette.pathBlocks),
                    cultivationBlocks = sanitizeIdList(palette.cultivationBlocks ?: palette.graveBlocks),
                    graveBlocks = null,
                    structureBlocks = sanitizeIdList(palette.structureBlocks),
                    decorations = sanitizeIdList(palette.decorations),
                    trophyBlocks = sanitizeIdList(palette.trophyBlocks),
                    pedestalBlock = stringOrNull(palette.pedestalBlock)
                )
            },
            graveyardPalette = null,
            pathBlocks = sanitizeIdList(definition.pathBlocks),
            cultivationBlocks = sanitizeIdList(definition.cultivationBlocks ?: definition.graveBlocks),
            graveBlocks = null,
            structureBlocks = sanitizeIdList(definition.structureBlocks),
            decorations = sanitizeIdList(definition.decorations),
            trophyBlocks = sanitizeIdList(definition.trophyBlocks),
            pedestalBlock = stringOrNull(definition.pedestalBlock),
            dimensionDrinkCoreBlock = stringOrNull(definition.dimensionDrinkCoreBlock),
            dimensionDrinkShellBlock = stringOrNull(definition.dimensionDrinkShellBlock),
            craterFillBlocks = sanitizeIdList(definition.craterFillBlocks)
        )
    }

    private fun sanitizeIdList(values: List<String>?): List<String>? =
        values.orEmpty().mapNotNull(::stringOrNull).takeIf { it.isNotEmpty() }

    private fun normalizeRewardTable(table: RewardTableDefinition): RewardTableDefinition {
        val id = requireNotNull(stringOrNull(table.id)) { "missing reward table id" }
        val pools: List<RewardPoolDefinition?> = table.pools.orEmpty()
        // Existing shipped no_bonus configs used a zero divisor but have no payout at all.
        val divisor = if (table.damagePerBonusRoll == 0f && pools.isEmpty() && table.killCurrency == null &&
            table.baseRolls == 0 && table.rollsPerKill == 0) RewardTableDefinition().damagePerBonusRoll
        else table.damagePerBonusRoll
        require(divisor.isFinite() && divisor > 0f) { "reward table '$id': damagePerBonusRoll must be finite and positive" }
        return table.copy(
            id = id,
            damagePerBonusRoll = divisor,
            killCurrency = table.killCurrency?.let { currency ->
                val item = stringOrNull(currency.item)
                if (item == null) {
                    null
                } else {
                    require(currency.perKill <= MAX_CURRENCY_PER_KILL) {
                        "reward table '$id': killCurrency.perKill must not exceed $MAX_CURRENCY_PER_KILL"
                    }
                    currency.copy(
                        item = item,
                        perKill = currency.perKill.coerceAtLeast(1),
                        burstSize = currency.burstSize.coerceAtLeast(1)
                    )
                }
            },
            pools = pools.mapIndexed { index, rawPool ->
                val pool = requireNotNull(rawPool) { "reward table '$id': null pool at index $index" }
                val poolId = requireNotNull(stringOrNull(pool.id)) { "reward table '$id': missing pool id at index $index" }
                require(pool.chance.isFinite()) { "reward table '$id', pool '$poolId': chance must be finite" }
                val entries: List<RewardEntryDefinition?> = pool.entries.orEmpty()
                val normalizedEntries = entries.mapIndexed { entryIndex, rawEntry ->
                    val entry = requireNotNull(rawEntry) { "reward table '$id', pool '$poolId': null entry at index $entryIndex" }
                    val item = requireNotNull(stringOrNull(entry.item)) { "reward table '$id', pool '$poolId': missing entry item at index $entryIndex" }
                    val minCount = entry.minCount.coerceAtLeast(1)
                    val maxCount = entry.maxCount.coerceAtLeast(minCount)
                    require(maxCount <= MAX_REWARD_COUNT) {
                        "reward table '$id', pool '$poolId': entry '$item' count must not exceed $MAX_REWARD_COUNT"
                    }
                    entry.copy(item = item, minCount = minCount, maxCount = maxCount, weight = entry.weight.coerceAtLeast(0))
                }
                require(normalizedEntries.sumOf { it.weight.toLong() } <= Int.MAX_VALUE) {
                    "reward table '$id', pool '$poolId': total weight must not exceed ${Int.MAX_VALUE}"
                }
                pool.copy(id = poolId, chance = pool.chance.coerceIn(0.0, 1.0), entries = normalizedEntries)
            }
        )
    }

    private fun normalizeWorldgenFamily(family: WorldgenFamilyDefinition): WorldgenFamilyDefinition {
        val id = requireNotNull(stringOrNull(family.id)) { "missing site family id" }
        return family.copy(
            id = id,
            siteShape = stringOrNull(family.siteShape) ?: "altar"
        )
    }

    private fun stringOrNull(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }

    private fun copyDefaultsIfMissing() {
        definitionsDir.createDirectories()
        rewardsDir.createDirectories()
        worldgenFamiliesDir.createDirectories()
        copyDefaultFolder("defaults/fonts", definitionsDir)
        copyDefaultFolder("defaults/rewards", rewardsDir)
        copyDefaultFolder("defaults/site_families", worldgenFamiliesDir)
    }

    private fun copyDefaultFolder(resourceFolder: String, targetDir: Path) {
        val listingStream = bundledResource("$resourceFolder/.index") ?: return
        listingStream.bufferedReader().useLines { lines ->
            lines.map(String::trim)
                .filter { it.isNotEmpty() }
                .forEach { fileName ->
                    val target = targetDir.resolve(fileName)
                    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return@forEach
                    val resource = bundledResource("$resourceFolder/$fileName") ?: return@forEach
                    resource.use { input -> installDefaultIfAbsent(target) { input.copyTo(it) } }
                }
        }
    }

    private fun <T : Any> loadDirectory(dir: Path, type: Class<T>, normalize: (T) -> T?): List<T> {
        return Files.list(dir).use { stream ->
            stream.filter { path -> path.name.endsWith(".json") }.sorted().toList().mapNotNull { path ->
                try {
                    Files.newBufferedReader(path).use { input ->
                        val root = JsonParser.parseReader(input)
                        require(root.isJsonObject) { "expected a nonempty JSON object" }
                        normalize(requireNotNull(gson.fromJson(root, type)) { "missing configuration" })
                    }
                } catch (failure: Exception) {
                    throw IllegalArgumentException("Invalid Font configuration $path: ${failure.message}", failure)
                }
            }
        }
    }

    private val SALIENCE_ASPECTS = setOf(
        "power", "motion", "endurance", "renewal", "control"
    )
}
