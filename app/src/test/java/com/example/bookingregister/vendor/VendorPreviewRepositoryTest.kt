package com.example.bookingregister.vendor

import com.example.bookingregister.catalogue.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class VendorPreviewRepositoryTest {
    private fun asset(name: String) = listOf(File("src/main/assets/catalogue/$name"),
        File("app/src/main/assets/catalogue/$name")).first { it.isFile }.readText(Charsets.UTF_8)
    private val seed by lazy { CatalogueSeed.parse(asset("expense-master.json"),
        asset("purchase-master.json"),asset("purchase-unit-defaults.json")) }
    private val a = CatalogueScope("demo-org","demo-a")
    private val b = CatalogueScope("demo-org","demo-b")
    private val foreign = CatalogueScope("demo-other","demo-a")
    private fun key(id:String,scope:CatalogueScope=a) = VendorKey(scope,"vendor_"+id)
    private fun repo(dependency: VendorArchiveDependency = VendorArchiveDependency.CLEAR) =
        VendorPreviewRepository(seed,setOf(a,b),archiveDependency={dependency})
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }
    private fun create(r:VendorPreviewRepository,k:VendorKey,name:String,op:String) =
        r.save(k,op,0,"",VendorMutation.Save(VendorProfile(name)))

    @Test fun exactReplayAndRevisionConflictsCannotDuplicateOrOverwrite() {
        val r=repo(); val k=key("one")
        val first=create(r,k,"Demo one","create")
        assertEquals(first,create(r,k,"Demo one","create"))
        invalid { create(r,k,"Changed","create") }
        invalid { create(r,key("two",b),"Demo one","create") }
        invalid { create(r,k,"Demo one","another") }
        val edit=r.save(k,"edit",1,"Rename supplier",VendorMutation.Save(VendorProfile("Renamed")))
        assertEquals(2L,edit.record.revision)
        invalid { r.save(k,"stale",1,"Stale change",VendorMutation.Save(VendorProfile("Stale"))) }
        assertEquals("Demo one",r.history(k).rows.first().record.profile.name)
        assertEquals("Renamed",r.get(k)?.profile?.name)
        assertEquals(2,r.history(k).rows.size)
    }

    @Test fun duplicateReviewMustMatchCurrentCandidatesIncludingArchives() {
        val r=repo(); val first=key("one"); val second=key("two")
        create(r,first,"Demo supplier","one")
        val p=VendorProfile("DEMO SUPPLIER")
        val seen=r.duplicates(second,p)
        assertEquals(1,seen.size)
        invalid { r.save(second,"two",0,"",VendorMutation.Save(p)) }
        r.save(first,"archive",1,"Inactive vendor",VendorMutation.Archive(true))
        invalid { r.save(second,"two",0,"",VendorMutation.Save(p,VendorDuplicateReview(seen,"Reviewed match"))) }
        val updated=r.duplicates(second,p)
        assertTrue(updated.single().archived)
        r.save(second,"two",0,"",VendorMutation.Save(p,VendorDuplicateReview(updated,"Different supplier")))
        assertEquals(2,r.page(a,visibility=VendorVisibility.ALL).rows.size)
    }

    @Test fun propertyIsolationAndForeignScopeDenied() {
        val r=repo()
        create(r,key("one"),"Same supplier","a-one")
        create(r,key("one",b),"Same supplier","b-one")
        assertTrue(r.duplicates(key("another",b),VendorProfile("Not matching")).isEmpty())
        assertEquals(listOf(a),r.page(a).rows.map { it.key.scope })
        assertEquals(listOf(b),r.page(b).rows.map { it.key.scope })
        invalid { r.page(foreign) }
        invalid { r.get(key("one",foreign)) }
        invalid { r.history(key("one",foreign)) }
        invalid { create(r,key("one",foreign),"Demo","foreign") }
    }

    @Test fun archiveDependencyFailsClosedAndRestorePreservesHistory() {
        for (dependency in listOf(VendorArchiveDependency.UNKNOWN,VendorArchiveDependency.ACTIVE_AGREEMENT)) {
            val r=repo(dependency); val k=key("one")
            create(r,k,"Demo","create")
            invalid { r.save(k,"archive",1,"Archive vendor",VendorMutation.Archive(true)) }
            assertFalse(r.get(k)!!.archived)
            assertEquals(1,r.history(k).rows.size)
        }
        val r=repo(); val k=key("one")
        create(r,k,"Demo","create")
        r.save(k,"archive",1,"Archive vendor",VendorMutation.Archive(true))
        assertTrue(r.page(a).rows.isEmpty())
        invalid { r.save(k,"edit",2,"Edit archived",VendorMutation.Save(VendorProfile("Changed"))) }
        r.save(k,"restore",2,"Restore vendor",VendorMutation.Archive(false))
        assertEquals(3L,r.get(k)?.revision)
        assertEquals(3,r.history(k).rows.size)
    }

    @Test fun boundedPagesAndHistoryRetainStableOrdering() {
        val r=repo()
        for(i in 0..4) create(r,key("v"+i),"Demo "+i,"create-"+i)
        val first=r.page(a,"demo",limit=2)
        val second=r.page(a,"demo",afterId=first.nextAfterId,limit=2)
        val third=r.page(a,"demo",afterId=second.nextAfterId,limit=2)
        assertEquals(listOf("vendor_v0","vendor_v1","vendor_v2","vendor_v3","vendor_v4"),
            (first.rows+second.rows+third.rows).map { it.key.id })
        assertNull(third.nextAfterId)
        invalid { r.page(a,limit=101) }
        val k=key("v0")
        r.save(k,"edit",1,"Rename vendor",VendorMutation.Save(VendorProfile("Renamed")))
        val h=r.history(k,limit=1)
        assertEquals(1L,h.nextAfterRevision)
        assertEquals(2L,r.history(k,afterRevision=h.nextAfterRevision!!).rows.single().record.revision)
    }

    @Test fun callerMutableSetsCannotRewriteHistoricalProfile() {
        val r=repo();val k=key("one"); val codes=mutableSetOf("HE0201")
        val p=VendorProfile("Demo",typeCodes=codes)
        r.save(k,"create",0,"",VendorMutation.Save(p))
        codes.clear()
        assertEquals(setOf("HE0201"),r.get(k)?.profile?.typeCodes)
        assertEquals(setOf("HE0201"),r.history(k).rows.single().record.profile.typeCodes)
    }

    @Test fun failedCatalogueAssignmentDoesNotConsumeOperationOrCreateVendor() {
        var settings=ScopedCatalogueSettings(a,categories=mapOf("HC02" to Activation.OFF))
        val r=VendorPreviewRepository(seed,setOf(a),catalogue={settings})
        val k=key("one"); val change=VendorMutation.Save(VendorProfile("Demo",typeCodes=setOf("HE0201")))
        invalid { r.save(k,"create",0,"",change) }
        assertNull(r.get(k))
        settings=ScopedCatalogueSettings(a)
        assertEquals(1L,r.save(k,"create",0,"",change).record.revision)
    }
}
