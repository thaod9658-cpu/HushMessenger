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
