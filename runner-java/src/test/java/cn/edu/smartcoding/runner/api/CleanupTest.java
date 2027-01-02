package cn.edu.smartcoding.runner.api;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;

class CleanupTest {
    static class RacingSandbox extends Sandbox {
        int tries;
        boolean gone;
        @Override boolean removeContainer(String name) { tries++; return false; }
        @Override boolean containerAbsent(String name) { return gone && tries>=2; }
    }
    @Test void autoRemovalInProgressMustFinishBeforeReuse() throws Exception {
        var worker=new RacingSandbox();
        worker.gone=true;
        worker.ensureRemoved("coding-test");
        assertThat(worker.tries).isEqualTo(2);
    }
    @Test void anUnconfirmedRemovalStillFailsClosed() {
        var worker=new RacingSandbox();
        assertThatThrownBy(()->worker.ensureRemoved("coding-test")).isInstanceOf(Sandbox.CleanupFailed.class);
    }
    @Test void interruptedWorkerStillConfirmsCleanupAndPreservesInterrupt() throws Exception {
        var worker=new RacingSandbox();
        worker.gone=true;
        Thread.currentThread().interrupt();
        try {
            worker.ensureRemoved("coding-test");
            assertThat(worker.tries).isEqualTo(2);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
