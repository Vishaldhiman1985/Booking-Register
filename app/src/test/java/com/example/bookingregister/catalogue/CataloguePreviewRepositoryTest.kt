package com.example.bookingregister.catalogue

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CataloguePreviewRepositoryTest {
    private fun asset(name: String) = listOf(File("src/main/assets/catalogue/$name"),
        File("app/src/main/assets/catalogue/$name")).first { it.isFile }.readText(Charsets.UTF_8)
    private val seed by lazy { CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),
        asset("purchase-unit-defaults.json")) }
    private val repo by lazy { CataloguePreviewRepository(seed) }
    private val group = CatalogueChange.CustomGroup(CustomCatalogueGroup("custom_tools","Demo Tools"))
    private val item = CatalogueChange.CustomItem(CustomCatalogueItem(
        HotelPurchaseItem("custom_tool","custom_tools","Demo Tool","piece",synonyms=listOf("spanner")), "box"))
    @Test fun revisionAndReplayRetainHistory() {
        val a = CatalogueChange.Category("HC02",Activation.OFF)
        val first = repo.save("demo-a","op1",0,"Hide",a)
        assertEquals(first,repo.save("demo-a","op1",0,"Hide",a))
        assertThrows(IllegalArgumentException::class.java) { repo.save("demo-a","op1",0,"Changed",a) }
        assertThrows(IllegalArgumentException::class.java) { repo.save("demo-b","op1",0,"Hide",a) }
        assertThrows(IllegalArgumentException::class.java) { repo.save("demo-a","op2",0,"Stale",a) }
        repo.save("demo-a","op3",1,"Show",a.copy(activation=Activation.ON))
        assertEquals(listOf(1L,2L),repo.history("demo-a",a).map { it.revision })
        assertEquals(a,repo.history("demo-a",a).first().change)
        assertTrue(repo.history("demo-b",a).isEmpty())
        assertEquals(Activation.ON,repo.settings("demo-a").categories["HC02"])
        assertTrue(repo.settings("demo-b").categories.isEmpty())
    }
    @Test fun customGroupAndItemArchivePreservesIdentity() {
        repo.save(null,"g",0,"Create",group)
        repo.save(null,"i",0,"Create",item)
        assertEquals("custom_tool",repo.searchItems("demo-a","spanner").single().id)
        assertEquals("box",repo.itemPreferences("demo-b","custom_tool").purchaseUnit)
        repo.save(null,"archive",1,"Retire",item.copy(value=item.value.copy(item=item.value.item.copy(active=false))))
        assertTrue(repo.searchItems("demo-a","spanner",includeInactive=false).isEmpty())
        assertFalse(repo.searchItems("demo-b","spanner").single().active)
        assertTrue((repo.history(null,item).first().change as CatalogueChange.CustomItem).value.item.active)
        assertThrows(IllegalArgumentException::class.java) {
            repo.save(null,"rename",2,"Change",item.copy(value=item.value.copy(item=item.value.item.copy(name="Other"))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            repo.save(null,"unit",2,"Change",item.copy(value=item.value.copy(item=item.value.item.copy(unit="kg"))))
        }
        repo.save(null,"reactivate",2,"Restore",item)
        assertTrue(repo.searchItems("demo-a","spanner",includeInactive=false).single().active)
        repo.save(null,"archive-g",1,"Retire group",group.copy(value=group.value.copy(active=false)))
        assertTrue(repo.searchItems("demo-b","spanner",includeInactive=false).isEmpty())
    }
    @Test fun invalidCustomAndScopeChangesAreRejectedWithoutHistory() {
        assertThrows(IllegalArgumentException::class.java) { repo.save("demo-a","x",0,"Wrong",group) }
        assertThrows(IllegalArgumentException::class.java) { repo.save(null,"x",0,"Missing group",item) }
        assertThrows(IllegalArgumentException::class.java) { repo.save("real-property","x",0,"Wrong",CatalogueChange.Group("grocery",Activation.ON)) }
        assertThrows(IllegalArgumentException::class.java) { repo.save("ALL","x",0,"Wrong",CatalogueChange.Group("grocery",Activation.ON)) }
        assertThrows(IllegalArgumentException::class.java) { repo.save(null,"x",0,"Duplicate",group.copy(value=group.value.copy(name="Grocery"))) }
        val duplicate = item.copy(value=item.value.copy(item=item.value.item.copy(categoryId="vegetables",name="  Potato  ")))
        assertThrows(IllegalArgumentException::class.java) { repo.save(null,"x",0,"Duplicate",duplicate) }
        val idCollision = item.copy(value=item.value.copy(item=item.value.item.copy(id="potato",categoryId="vegetables")))
        assertThrows(IllegalArgumentException::class.java) { repo.save(null,"x",0,"Collision",idCollision) }
        assertTrue(repo.history(null,item).isEmpty())
        assertTrue(repo.groups().isEmpty())
        assertTrue(repo.items().isEmpty())
    }
    @Test fun stockSelectionIncludesOnlyActivePhysicalCustomItems() {
        repo.save(null,"g",0,"Create",group); repo.save(null,"i",0,"Create",item)
        val pref=CataloguePolicy.defaults("HE0702").copy(stockable=true,groupIds=setOf("custom_tools"))
        val type=CatalogueChange.Type("HE0702",pref)
        repo.save("demo-a","type",0,"Link",type)
        assertEquals(listOf("custom_tool"),repo.physicalItems("demo-a","HE0702").map { it.id })
        assertTrue(repo.physicalItems("demo-b","HE0702").isEmpty())
        repo.save("demo-a","hide",0,"Hide item",CatalogueChange.Item("custom_tool",
            ItemPreferences(Activation.OFF,"piece","Maintenance")))
        assertTrue(repo.physicalItems("demo-a","HE0702").isEmpty())
        assertThrows(IllegalArgumentException::class.java) { repo.save("demo-a","type2",1,"Validate",type) }
        assertTrue(repo.searchItems("demo-b","spanner",includeInactive=false).isNotEmpty())
    }
    @Test fun mutableInputDoesNotChangeStoredRevision() {
        val links=mutableSetOf("grocery")
        val change=CatalogueChange.Type("HE0201",CataloguePolicy.defaults("HE0201").copy(groupIds=links))
        repo.save("demo-a","mutable",0,"Set",change)
        links.clear()
        assertEquals(setOf("grocery"),repo.settings("demo-a").types.getValue("HE0201").groupIds)
        assertEquals(setOf("grocery"),(repo.history("demo-a",change).single().change as CatalogueChange.Type).preference.groupIds)
    }
}
