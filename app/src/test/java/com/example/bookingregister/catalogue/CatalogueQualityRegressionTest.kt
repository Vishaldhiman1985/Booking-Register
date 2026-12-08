package com.example.bookingregister.catalogue

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CatalogueQualityRegressionTest {
    private val seed by lazy {
        fun asset(name:String) = listOf(File("src/main/assets/catalogue/$name"),File("app/src/main/assets/catalogue/$name"))
            .first { it.isFile }.readText()
        CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),asset("purchase-unit-defaults.json"))
    }

    @Test fun snapshotMatchesIndividualPreferencesForEverySeedItemAndCustomOverride() {
        val repo = CataloguePreviewRepository(seed)
        val custom = CatalogueChange.CustomItem(CustomCatalogueItem(
            HotelPurchaseItem("custom_test",seed.groups.first().id,"Unique QA test item","kg"),"gram"))
        repo.save(null,"create",0,"Demo",custom)
        val rice = seed.itemsById.getValue("rice")
        repo.save("demo-a","hide",0,"Demo",CatalogueChange.Item(rice.id,
            CataloguePolicy.defaultItem(seed,rice).copy(activation=Activation.OFF)))
        for (property in CataloguePreviewRepository.PROPERTIES) {
            val snapshot = repo.itemPreferencesSnapshot(property)
            assertEquals(1319,snapshot.size)
            snapshot.forEach { (id,p) -> assertEquals(repo.itemPreferences(property,id),p) }
        }
    }

    @Test fun managementPagesHaveStableBoundedRowsAndNoOverlap() {
        val records = (0..120).map { i -> DemoCustomRecord(CatalogueChange.CustomGroup(
            CustomCatalogueGroup("custom_$i","QA group $i")),1) }
        val overview = DemoCustomOverview(DemoCatalogueScope.A,emptyList(),records)
        val first = overview.page(0)
        val second = overview.page(requireNotNull(first.nextOffset))
        val third = overview.page(requireNotNull(second.nextOffset))
        assertEquals(listOf(50,50,21),listOf(first.rows.size,second.rows.size,third.rows.size))
        assertEquals(records,first.rows+second.rows+third.rows)
        assertNull(third.nextOffset)
        assertThrows(IllegalArgumentException::class.java) { overview.page(-1) }
        assertTrue(overview.copy(records=emptyList()).page(0).rows.isEmpty())
    }

    @Test fun reportRepresentativeLocalSearchTimingWithoutDevicePerformanceClaim() {
        val p = CatalogueScreenProjection(seed,CataloguePreviewRepository(seed))
        val samples = listOf(
            CatalogueFilters(tab=CatalogueTab.ITEMS),
            CatalogueFilters(tab=CatalogueTab.ITEMS,query="rice"),
            CatalogueFilters(tab=CatalogueTab.ITEMS,scope=DemoCatalogueScope.ALL,reviewOnly=true),
            CatalogueFilters(query="gas"),
            CatalogueFilters(parentId="HC02",stockableOnly=true),
            CatalogueFilters(query="__no_such_catalogue_record__")
        )
        repeat(3) { samples.forEach { p.page(it) } }
        val times = mutableListOf<Long>()
        repeat(10) {
            samples.forEach { f ->
                val start = System.nanoTime()
                val page = p.page(f)
                times.add(System.nanoTime()-start)
                assertTrue(page.rows.size <= 50)
                assertEquals(f,page.filters)
            }
        }
        val sorted = times.sorted()
        fun percentile(n:Int) = sorted[((sorted.size*n+99)/100-1).coerceAtLeast(0)]/1_000_000.0
        println("CATALOGUE_JVM_SEARCH_TIMING samples="+sorted.size+" median_ms="+percentile(50)+" p95_ms="+percentile(95)+" max_ms="+percentile(100))
    }
}
