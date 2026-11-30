package com.gitee.huanminabc.test.nullchain.common;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.NullCheck;
import com.gitee.huanminabc.nullchain.common.NullByteBuddy;
import com.gitee.huanminabc.nullchain.common.NullEmptyMember;
import com.gitee.huanminabc.test.nullchain.entity.UserExtEntity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 空对象标记字段缓存的行为回归。
 */
public class NullEmptyMemberCacheTest {

    static class WithField implements NullCheck {
        private boolean $NULL_MEMBER_EMPTY$;

        WithField(boolean empty) {
            this.$NULL_MEMBER_EMPTY$ = empty;
        }

        @Override
        public boolean isEmpty() {
            return $NULL_MEMBER_EMPTY$;
        }
    }

    static class WithoutField implements NullCheck {
        @Override
        public boolean isEmpty() {
            return false;
        }
    }

    @Test
    public void cachesFieldPresenceAndAbsence() {
        WithField empty = new WithField(true);
        WithField normal = new WithField(false);
        WithoutField withoutField = new WithoutField();

        assertTrue(NullEmptyMember.getEmptyMember(empty));
        assertTrue(NullEmptyMember.getEmptyMember(empty));
        assertFalse(NullEmptyMember.getEmptyMember(normal));
        assertFalse(NullEmptyMember.getEmptyMember(normal));

        assertFalse(NullEmptyMember.getEmptyMember(withoutField));
        assertFalse(NullEmptyMember.getEmptyMember(withoutField));
    }

    @Test
    public void createEmptyProxyStillReportsEmpty() {
        UserExtEntity empty = Null.createEmpty(UserExtEntity.class);
        UserExtEntity normal = new UserExtEntity();

        assertTrue(NullByteBuddy.getEmptyMember(empty));
        assertTrue(NullEmptyMember.getEmptyMember(empty));
        assertFalse(NullEmptyMember.getEmptyMember(normal));
        assertFalse(NullEmptyMember.getEmptyMember(normal));
    }

    @Test
    public void normalNullExtDirectChainStillWorks() {
        UserExtEntity entity = new UserExtEntity();
        entity.setName("alice");

        assertEquals("alice", entity.map(UserExtEntity::getName).orElse("fallback"));
        assertTrue(entity.map(UserExtEntity::getPass).is());
    }
}
