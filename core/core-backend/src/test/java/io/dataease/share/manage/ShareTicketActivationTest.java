package io.dataease.share.manage;

import io.dataease.share.dao.auto.entity.CoreShareTicket;
import io.dataease.share.dao.auto.entity.XpackShare;
import io.dataease.share.dao.auto.mapper.CoreShareTicketRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShareTicketActivationTest {
    @Test void passwordChallengeDoesNotConsumeTicketLifetime(){
        var manager=new ShareTicketManage();
        var repository=mock(CoreShareTicketRepository.class);
        ReflectionTestUtils.setField(manager,"coreShareTicketRepository",repository);
        var ticket=new CoreShareTicket();
        ticket.setId(1L);ticket.setUuid("share");ticket.setExp(1L);
        var share=new XpackShare();
        share.setUuid("share");share.setTicketRequire(true);
        when(repository.findOne(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<CoreShareTicket>>any())).thenReturn(Optional.of(ticket));
        when(repository.findForActivation("ticket")).thenReturn(Optional.of(ticket));
        assertTrue(manager.validateTicket("ticket",share,false).isTicketValid());
        assertNull(ticket.getAccessTime());
        verify(repository,never()).saveAndFlush(any());
        assertTrue(manager.validateTicket("ticket",share,true).isTicketValid());
        Long started=ticket.getAccessTime();
        assertNotNull(started);
        manager.validateTicket("ticket",share,true);
        assertEquals(started,ticket.getAccessTime());
        verify(repository,times(1)).saveAndFlush(ticket);
    }

    @Test void expiredShareCannotConsumeTicketOrReadItsArguments() {
        var manager = new ShareTicketManage();
        var repository = mock(CoreShareTicketRepository.class);
        ReflectionTestUtils.setField(manager, "coreShareTicketRepository", repository);
        var share = new XpackShare();
        share.setUuid("share");
        share.setTicketRequire(true);
        share.setExp(1L);
        assertFalse(manager.validateTicket("ticket", share, true).isTicketValid());
        verifyNoInteractions(repository);
    }

    @Test void invalidLegacyDurationCannotActivateTicket() {
        var manager = new ShareTicketManage();
        var repository = mock(CoreShareTicketRepository.class);
        ReflectionTestUtils.setField(manager, "coreShareTicketRepository", repository);
        var share = new XpackShare();
        share.setUuid("share");
        var ticket = new CoreShareTicket();
        ticket.setUuid("share");
        ticket.setExp(Long.MAX_VALUE);
        when(repository.findForActivation("ticket")).thenReturn(Optional.of(ticket));
        assertFalse(manager.validateTicket("ticket", share, true).isTicketValid());
        assertNull(ticket.getAccessTime());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test void overflowedLegacyExpiryFailsClosed(){
        var manager=new ShareTicketManage();
        var repository=mock(CoreShareTicketRepository.class);
        ReflectionTestUtils.setField(manager,"coreShareTicketRepository",repository);
        var ticket=new CoreShareTicket();
        ticket.setId(1L);ticket.setUuid("share");ticket.setExp(Long.MAX_VALUE);ticket.setAccessTime(1L);
        var share=new XpackShare();share.setUuid("share");
        when(repository.findById(1L)).thenReturn(Optional.of(ticket));
        assertThrows(IllegalArgumentException.class,()->manager.verifyTokenTicket(1L,share));
    }
}
