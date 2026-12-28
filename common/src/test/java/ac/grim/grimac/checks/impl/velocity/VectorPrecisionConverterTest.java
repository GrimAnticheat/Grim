package ac.grim.grimac.checks.impl.velocity;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.util.LpVector3d;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class VectorPrecisionConverterTest {
    private PacketEventsAPI<?> previousApi;

    @BeforeEach
    void setUp() {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
        when(api.getServerManager()).thenReturn(server);
        when(server.getVersion()).thenReturn(ServerVersion.V_1_8_8);
        PacketEvents.setAPI(api);
    }

    @AfterEach
    void tearDown() {
        PacketEvents.setAPI(previousApi);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 1.0E-5, 0.001, 0.4, 1, 3.9, 4.1, 30})
    void legacyToLpMatchesTheRealPacket(double size) {
        Random random = new Random(1);
        for (int i = 0; i < 1000; i++) {
            Vector3d vector = new Vector3d(random.nextDouble(-1, 1) * size, random.nextDouble(-1, 1) * size, i % 10 == 0 ? size : 0);
            assertEquals(writeAndRead(vector), VectorPrecisionConverter.legacyToLp(vector));
        }
    }

    private static Vector3d writeAndRead(Vector3d vector) {
        ByteBuf buf = Unpooled.buffer();
        try {
            PacketWrapper<?> wrapper = PacketWrapper.createUniversalPacketWrapper(buf);
            LpVector3d.write(wrapper, vector);
            return LpVector3d.read(wrapper);
        } finally {
            buf.release();
        }
    }
}
