package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class LassoGeometryTest {
    private fun p(x:Int,y:Int)=LassoPoint(x.toFloat(),y.toFloat())
    private val rectangle=LassoRegion(listOf(p(0,0),p(10,0),p(10,10),p(0,10)))
    @Test fun boundariesAreInclusiveButNotExclusive() {
        assertTrue(rectangle.selectsTriangle(p(0,3),p(2,3),p(1,4),LassoInclusion.INCLUSIVE))
        assertFalse(rectangle.selectsTriangle(p(0,3),p(2,3),p(1,4),LassoInclusion.EXCLUSIVE))
        assertTrue(rectangle.selectsTriangle(p(1,3),p(2,3),p(1,4),LassoInclusion.EXCLUSIVE))
        assertFalse(rectangle.selectsTriangle(p(-3,3),p(-2,3),p(-1,4),LassoInclusion.INCLUSIVE))
    }
    @Test fun sparseCrossingAndEnclosingInkAreInclusive() {
        assertTrue(rectangle.selectsTriangle(p(-5,5),p(15,5),p(15,6),LassoInclusion.INCLUSIVE))
        assertTrue(rectangle.selectsTriangle(p(-20,-20),p(50,-20),p(-20,50),LassoInclusion.INCLUSIVE))
        assertFalse(rectangle.selectsTriangle(p(-5,5),p(15,5),p(15,6),LassoInclusion.EXCLUSIVE))
    }
    @Test fun concaveBoundaryRejectsTriangleEvenWhenAllVerticesAreInside() {
        val notch=LassoRegion(listOf(p(0,0),p(10,0),p(10,10),p(6,10),p(6,3),p(4,3),p(4,10),p(0,10)))
        assertFalse(notch.selectsTriangle(p(2,8),p(8,8),p(2,2),LassoInclusion.EXCLUSIVE))
        assertTrue(notch.selectsTriangle(p(2,8),p(8,8),p(2,2),LassoInclusion.INCLUSIVE))
    }
    @Test fun selfIntersectionUsesEvenOddAndRejectsBoundaryContact() {
        val bow=LassoRegion(listOf(p(0,0),p(10,10),p(0,10),p(10,0)))
        assertTrue(bow.selectsTriangle(p(4,1),p(6,1),p(5,2),LassoInclusion.EXCLUSIVE))
        assertFalse(bow.selectsTriangle(p(1,4),p(2,4),p(1,5),LassoInclusion.INCLUSIVE))
        assertFalse(bow.selectsTriangle(p(5,5),p(5,6),p(6,6),LassoInclusion.EXCLUSIVE))
    }
}
