package com.andyvale.notetaking.feature.editor

import org.junit.Assert.*
import org.junit.Test

class PagePreloadPolicyTest {
    @Test fun oneOrHundredsOfPagesDependOnResourcesNotPageCaps() {
        val light=List(150) { PagePreparationCost(8192,1.0) }
        val roomy=PreloadResources(8L*1024*1024)
        assertEquals(150,PagePreloadPolicy.window(light,70,emptySet(),1,roomy,0.0).size)
        val heavy=List(150) { PagePreparationCost(9L*1024*1024,500.0) }
        assertEquals(listOf(70),PagePreloadPolicy.window(heavy,70,emptySet(),1,roomy,0.0))
    }
    @Test fun nearestCenteredPagesWinWithDirectionOnlyBreakingTies() {
        val costs=List(20) { PagePreparationCost(100,1.0) }
        val budget=PreloadResources(500)
        assertEquals(listOf(10,11,9,12,8),PagePreloadPolicy.window(costs,10,emptySet(),1,budget,0.0))
        assertEquals(listOf(10,9,11,8,12),PagePreloadPolicy.window(costs,10,emptySet(),-1,budget,0.0))
    }
    @Test fun workAndPowerLimitsStopSpeculationButReuseAlreadyReadyPages() {
        val costs=List(10) { PagePreparationCost(100,500.0) }
        val budget=PreloadResources(10000,1000.0)
        assertEquals(3,PagePreloadPolicy.window(costs,0,emptySet(),1,budget,0.0).size)
        assertEquals(listOf(0,1,2),PagePreloadPolicy.window(costs,0,setOf(0,1,2),1,budget.copy(speculationAllowed=false),0.0))
        assertEquals(listOf(0),PagePreloadPolicy.window(costs,0,emptySet(),1,budget,1000.0))
    }
    @Test fun expansionReservePreventsChurnButDoesNotEvictReadyNeighboursPrematurely() {
        val costs=listOf(PagePreparationCost(300,1.0),PagePreparationCost(700,1.0))
        val budget=PreloadResources(1000,admissionReserveBytes=100)
        assertEquals(listOf(0),PagePreloadPolicy.window(costs,0,emptySet(),1,budget,0.0))
        assertEquals(listOf(0,1),PagePreloadPolicy.window(costs,0,setOf(0,1),1,budget,0.0))
    }
    @Test fun budgetsRespectDeviceClassAndActualSystemHeadroom() {
        val mib=1024L*1024
        assertEquals(64*mib,PagePreloadPolicy.memoryBudget(256,false,1024*mib))
        assertEquals(16*mib,PagePreloadPolicy.memoryBudget(128,true,1024*mib))
        assertEquals(8*mib,PagePreloadPolicy.memoryBudget(256,false,64*mib))
        assertEquals(0,PagePreloadPolicy.memoryBudget(256,false,0))
    }
}
