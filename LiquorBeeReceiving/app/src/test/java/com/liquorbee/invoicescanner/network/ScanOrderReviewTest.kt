package com.liquorbee.invoicescanner.network
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response
import retrofit2.HttpException

class ScanOrderReviewTest {
    @Test fun caseSelectionPreservesDistinctItemIdAndReviewedQuantities() {
        val gson=Gson()
        val found=gson.fromJson("""[
            {"itemId":"bottle-id","name":"Product","sku":"SHARED","upc":"12345678"},
            {"itemId":"case-id","name":"Product - Case (12)","sku":"SHARED","upc":"12345678"}
        ]""",Array<QuanticInventorySearchResultDto>::class.java)
        assertEquals(2,found.size)
        val chosen=found.single { it.itemId=="case-id" }
        assertTrue(chosen.name!!.contains("Case (12)"))
        val units=ScanUnitCorrection(2,1,java.math.BigDecimal("20"),java.math.BigDecimal.ZERO,java.math.BigDecimal("40"))
        val saved=gson.toJsonTree(ScanCorrectionSave(53030,"saved-version",units,chosen.itemId)).asJsonObject
        assertEquals("case-id",saved["selectedItemId"].asString)
        assertEquals(2,saved["unitEdit"].asJsonObject["totalUnitsReceived"].asInt)
        assertEquals(1,saved["unitEdit"].asJsonObject["unitsPerCase"].asInt)
        val search=HennyAdminApi::class.java.methods.single { it.name=="searchOrderItems" }
        assertEquals("InvoiceOcrScan/SearchOrderItems/{invoiceId}",search.getAnnotation(retrofit2.http.GET::class.java)!!.value)
    }

    @Test fun removalUsesTheVersionedReviewContract() {
        assertEquals("{\"version\":\"saved-version\"}",Gson().toJson(ScanItemRemoval("saved-version")))
        val method=HennyAdminApi::class.java.methods.single { it.name=="removeOrderItem" }
        assertEquals("InvoiceOcrScan/RemoveOrderItem/{invoiceId}/{lineId}",method.getAnnotation(retrofit2.http.POST::class.java)!!.value)
        val response=Gson().fromJson("""{"isEditable":true,"batchId":"batch","lines":[],"reconciliation":{"totals":{"invoiceTotal":28063.75},"issues":[],"isBalanced":true}}""",ScanOrderReview::class.java)
        assertTrue(response.lines.isEmpty());assertEquals(28063.75,response.reconciliation.totals.invoiceTotal!!,0.001)
    }


    private val json="""{"lineId":53030,"version":"saved-version","itemConfirmed":false,"isMiscCharge":true,"issues":{"item":"Confirm this item"},"source":{"caseQty":1,"bottleQty":0,"packSize":24,"unitCostBasis":"net_per_unit","extendedTotal":217.2,"futureField":"keep me"}}"""
    @Test fun correctionsKeepServerVersionUnknownFieldsAndOriginalValues() {
        val row=Gson().fromJson(json,ScanLineReview::class.java)
        val source=row.source.deepCopy();source.addProperty("caseQty",2)
        val edited=Gson().toJsonTree(row.copy(source=source)).asJsonObject
        assertEquals("saved-version",edited["version"].asString)
        assertEquals("keep me",edited["source"].asJsonObject["futureField"].asString)
        assertEquals("1",row.source.text("caseQty"))
        assertTrue(row.needsReview);assertTrue(row.isMiscCharge)
    }
    @Test fun pricingStepRequiresRealRowsAndNoLineIssuesButTotalsAreOptional() {
        val row=Gson().fromJson(json,ScanLineReview::class.java)
        val clean=row.copy(issues=emptyMap())
        val totals=ScanReconciliation(ScanTotals(100.0,0.0,0.0,0.0),100.0,100.0,0.0,true,emptyList())
        val review=ScanOrderReview(true,"batch",totals,listOf(clean))
        assertTrue(review.readyForPricing)
        assertFalse(review.copy(lines=listOf(row)).readyForPricing)
        assertFalse(review.copy(lines=emptyList()).readyForPricing)
        assertTrue(review.copy(reconciliation=totals.copy(isBalanced=false)).readyForPricing)
        assertTrue(review.copy(reconciliation=totals.copy(issues=listOf("Check fee"))).readyForPricing)
    }
    @Test fun successfulEmptyResponseIsAccepted() { Response.success<Unit>(null).requireSuccess() }
    @Test fun serverRejectionIsNotReportedAsSuccess() {
        try { Response.error<Unit>(400,"Please correct the printed amount".toResponseBody()).requireSuccess();fail("Expected server rejection") }
        catch(e:HttpException) { assertEquals("Please correct the printed amount",apiError(e)) }
    }
    @Test fun oldResponseDoesNotInferMiscFromProductName() {
        val row=Gson().fromJson("""{"lineId":1,"source":{"description":"MISC"},"issues":{}}""",ScanLineReview::class.java)
        assertFalse(row.isMiscCharge);assertFalse(row.needsReview)
    }
}
