package com.gitee.huanminabc.test.nullchain.leaf.calculate;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.NullChainException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * B4-5：BigDecimal 除数按自身数值判零。
 */
public class NullCalculateDivisorTest {

    @Test
    public void tinyNonZeroDivisorShouldNotUnderflowToZero() {
        BigDecimal tiny = new BigDecimal("1E-400");

        assertEquals(1, Null.ofCalc(tiny).div(tiny).map(value -> value).get().signum());
        assertEquals(1, Null.ofCalc(tiny).div(null, tiny).map(value -> value).get().signum());
    }

    @Test
    public void trueZeroDivisorShouldStillFailForBothOverloads() {
        assertThrows(NullChainException.class,
                () -> Null.ofCalc(1).div(BigDecimal.ZERO).map(value -> value).get());
        assertThrows(NullChainException.class,
                () -> Null.ofCalc(1).div(null, BigDecimal.ZERO).map(value -> value).get());
    }

    @Test
    public void normalDivisionShouldKeepExistingRounding() {
        BigDecimal result = Null.ofCalc(10).div(3).map(value -> value).get();
        assertEquals(new BigDecimal("3.333333333333333"), result);

        BigDecimal decimal = Null.ofCalc(new BigDecimal("1.5")).div(0.5).map(value -> value).get();
        assertEquals(new BigDecimal("3"), decimal);
    }
}
