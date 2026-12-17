package e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Empty;
import io.littlehorse.sdk.common.proto.LittleHorseGrpc.LittleHorseBlockingStub;
import io.littlehorse.sdk.common.proto.LittleHorseVersion;
import io.littlehorse.test.LHTest;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

@LHTest
public class ServerVersionTest {
    private LittleHorseBlockingStub client;

    @Test
    void shouldReturnConsistentVersionsForConcurrentRequests() {
        Empty request = Empty.getDefaultInstance();
        LittleHorseVersion expected = client.getServerVersion(request);

        IntStream.range(0, 16).parallel().forEach(i -> assertThat(client.getServerVersion(request))
                .isEqualTo(expected));
    }
}
