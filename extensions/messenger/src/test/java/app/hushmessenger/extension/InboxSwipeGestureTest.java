package app.hushmessenger.extension;

import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public class InboxSwipeGestureTest {
    private static final int SLOP = 8;
    private static final int TIMEOUT = 500;

    @Test public void s4ReplayRebindCancellationAndReentry() {
        Random random = new Random(348119480L);
        int accepted = 0, wrong = 0;
        for (int n = 0; n < 20000; n++) {
            InboxSwipeGesture g = new InboxSwipeGesture();
            long epoch = n * 4L;
            Object session = new Object(), current = session;
            Object item = new Object(), bound = item;
            int pointer = random.nextInt(10);
            boolean rtl = random.nextBoolean();
            float dx = random.nextBoolean() ? -120 : 120;
            int side = (dx < 0 ^ rtl) ? 1 : 0;
            g.start(epoch, 20, pointer, 200, 200);
            assertFalse(g.move(epoch, 22, pointer, 1, 201, 201, SLOP, TIMEOUT, rtl, true));
            assertTrue(g.move(epoch, 27, pointer, 1, 200+dx, 201, SLOP, TIMEOUT, rtl, true));
            int event = random.nextInt(13);
            switch (event) {
                case 0: g.cancel(); break;
                case 1: bound = new Object(); epoch++; break;
                case 2: bound = new Object(); epoch++; bound = item; epoch++; break;
                case 3: current = new Object(); break;
                case 4: g.move(epoch, 30, pointer, 2, 205, 202, SLOP, TIMEOUT, rtl, true); break;
                case 5: pointer++; break;
                case 6: side ^= 1; break;
                case 7: g.move(epoch, 30, pointer, 1, Float.NaN, 200, SLOP, TIMEOUT, rtl, true); break;
                case 8: g.cancel(); g.start(epoch+1, 40, pointer, 220, 200); break;
                default: break;
            }
            g.up(epoch,pointer,1);
            if (event == 9) g.up(epoch,pointer,1);
            g.open(epoch,side,session == current && bound == item);
            if (event == 10) g.cancel();
            if (event == 11) epoch += 2;
            boolean first = g.consume(epoch,side,session == current && bound == item);
            boolean second = g.consume(epoch,side,true);
            boolean opposite = g.consume(epoch,1-side,true);
            if (first) accepted++;
            if (first != (event == 12) || second || opposite) wrong++;
        }
        assertTrue("positive controls must dispatch", accepted > 1000);
        assertEquals(0,wrong);
        System.out.println("S4 seed=348119480 sequences=20000 accepted="+accepted+" incorrect="+wrong);
    }

    @Test public void s4ReplayFullSwipeRetreatRebindAndSession() {
        Random random = new Random(348119480L);
        int accepted = 0, wrong = 0;
        for (int n=0; n<20000; n++) {
            InboxSwipeGesture g = new InboxSwipeGesture();
            int sign = random.nextBoolean() ? 1 : -1;
            boolean rtl = random.nextBoolean();
            int side = InboxSwipeGesture.direction(sign,rtl);
            long epoch = n;
            int event = random.nextInt(10);
            g.start(epoch,0,0,0,0);
            assertTrue(g.move(epoch,10,0,1,sign*350,0,8,500,rtl,true));
            g.gate(side,350,250,event != 0);
            if (event == 1) {
                g.move(epoch,20,0,1,sign*125,0,8,500,rtl,true);
                g.gate(side,125,250,true);
            }
            if (event == 2) epoch += 2;
            if (event == 3) g.cancel();
            if (event == 4) g.move(epoch,20,0,2,sign*360,0,8,500,rtl,true);
            g.up(epoch,0,1);
            g.releaseAt(sign*(event == 5 ? 200 : 350),rtl);
            boolean ready = event != 6 && g.crossed;
            boolean sent = ready && g.consume(epoch,event == 7 ? 1-side : side,event != 8);
            if (sent) accepted++;
            if (sent != (event == 9) || sent && g.consume(epoch,side,true)) wrong++;
        }
        assertTrue(accepted>1500);
        assertEquals(0,wrong);
        System.out.println("S4 full seed=348119480 sequences=20000 accepted="+accepted+" incorrect="+wrong);
    }

    @Test public void s5FullThresholdAndRetreatInBothDirections() {
        for (boolean rtl : new boolean[]{false,true}) for (int sign : new int[]{-1,1}) {
            int side = InboxSwipeGesture.direction(sign,rtl);
            int tray = side == 1 ? 200 : 100;
            float threshold = InboxSwipeGesture.threshold(500,tray);
            assertEquals(side == 1 ? 280f : 250f,threshold,0f);
            assertEquals(0f,InboxSwipePill.blend(tray,tray,threshold),0f);
            assertEquals(.5f,InboxSwipePill.blend((tray+threshold)/2,tray,threshold),.001f);
            assertEquals(1f,InboxSwipePill.blend(threshold,tray,threshold),0f);
            assertEquals(0f,InboxSwipePill.blend(Float.NaN,tray,threshold),0f);
            InboxSwipeGesture g = new InboxSwipeGesture();
            g.start(1,0,0,0,0);
            assertTrue(g.move(1,5,0,1,sign*threshold,0,8,500,rtl,true));
            assertFalse(g.gate(side,threshold-1,threshold,true));
            assertFalse(g.gate(side,threshold,threshold,false));
            assertFalse(g.gate(1-side,threshold,threshold,true));
            assertTrue(g.gate(side,threshold,threshold,true));
            assertTrue(g.move(1,10,0,1,sign*tray,0,8,500,rtl,true));
            assertFalse(g.gate(side,tray,threshold,true));
            assertTrue(g.up(1,0,1));
            g.releaseAt(sign*threshold,rtl);
            assertTrue(g.open(1,side,true));
            assertFalse(g.gate(side,threshold,threshold,true));
            g.cancel();
            assertFalse(g.crossed);
        }
    }

    @Test public void s5StrictSlopDirectionAndNoAutomaticDispatch() {
        for (boolean rtl : new boolean[]{true,false}) for (int sign : new int[]{-1,1}) {
            for (int dx : new int[]{7,8,9,99,100,101,139,140,141,179,180,181,10000}) {
                InboxSwipeGesture g = new InboxSwipeGesture();
                g.start(1,0,1,0,0);
                boolean moving = g.move(1,20,1,1,sign*dx,0,SLOP,TIMEOUT,rtl,true);
                assertEquals(dx > SLOP,moving);
                if (!moving) continue;
                int direction = sign < 0 ^ rtl ? 1 : 0;
                assertEquals(direction,g.side);
                assertFalse(g.consume(1,direction,true));
                assertTrue(g.up(1,1,1));
                assertFalse(g.consume(1,direction,true));
                assertTrue(g.open(1,direction,true));
                assertEquals(InboxSwipeGesture.OPEN,g.state);
                assertFalse(g.consume(1,1-direction,true));
                assertTrue(g.consume(1,direction,true));
                assertFalse(g.consume(1,direction,true));
            }
        }
        InboxSwipeGesture g = new InboxSwipeGesture();
        g.start(1,0,1,0,0);
        assertFalse(g.move(1,20,1,1,15,10,8,500,false,true));
        assertFalse(g.move(1,30,1,1,200,10,8,500,false,true));
        g.start(1,0,1,0,0);
        assertFalse(g.move(1,500,1,1,400,0,8,500,false,true));
        g.start(1,0,1,0,0);
        assertFalse(g.move(1,20,1,1,400,0,8,500,false,false));
        g.start(1,0,1,0,0);
        assertTrue(g.move(1,10,1,1,-400,0,8,500,false,false));
        assertTrue(g.move(1,30,1,1,100,0,8,500,false,false));
        assertTrue(g.up(1,1,1));
        assertFalse(g.open(1,0,true));
    }
}
