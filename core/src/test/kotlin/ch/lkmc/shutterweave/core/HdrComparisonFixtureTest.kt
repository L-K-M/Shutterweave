package ch.lkmc.shutterweave.core

import kotlin.math.sqrt
import kotlin.test.*

class HdrComparisonFixtureTest {
    @Test fun equalFrameBudgetSyntheticBracketsPreserveHighlightAndReduceShadowNoise() {
        val width=12; val height=12; val n=width*height
        fun truth(p:Int):Float { val x=p%width; val y=p/width; return if(x>=10) .95f else .05f+((x*x*7+y*y*11+x*y*3)%17)*.005f }
        fun fixture(seed:Int, long:Boolean):LinearFrame {
            val data=FloatArray(n*3); val mask=BooleanArray(n)
            for(p in 0 until n) {
                val base=truth(p); val noise=if(((p*31+seed*19)%23)<11) -1f else 1f
                val clipped=long && p%width>=10
                mask[p]=!clipped
                for(c in 0..2) data[p*3+c]=base+noise*(if(long) .006f else .04f)
            }
            return LinearFrame(width,height,data,mask)
        }
        // Two short and two long frames use the same frame count as each four-frame control.
        fun run(seed:Int):Triple<LinearFrame,LinearFrame,LinearFrame> {
            val short=listOf(fixture(seed,false),fixture(seed+1,false)); val long=listOf(fixture(seed+2,true),fixture(seed+3,true))
            val merged=assertNotNull(processHdrReference(short,long,DoubleArray(n){.0016},DoubleArray(n){.000036},.2f,0))
            val shortControl=BracketStack(width,height); repeat(4){shortControl.add(fixture(seed+it,false))}
            val longControl=BracketStack(width,height); repeat(4){longControl.add(fixture(seed+it,true))}
            return Triple(merged.fused,shortControl.mean(),longControl.mean())
        }
        val a=run(0); val b=run(5)
        fun temporal(first:LinearFrame, second:LinearFrame):Double {
            var sum=0.0; var count=0
            for(y in 2..9) for(x in 1..7) { val p=y*width+x; val d=(first.rgb[p*3]-second.rgb[p*3]).toDouble(); sum+=d*d; count++ }
            return sqrt(sum/count/2)
        }
        assertTrue(temporal(a.first,b.first) < temporal(a.second,b.second)*.8)
        val highlight=5*width+11
        assertTrue(a.first.valid[highlight]); assertFalse(a.third.valid[highlight]); assertTrue(a.first.rgb[highlight*3]>.85f)
    }
}
