package dev.lu15.voicechat;

import dev.lu15.voicechat.event.PlayerJoinVoiceChatEvent;
import dev.lu15.voicechat.network.minecraft.MinecraftPacketHandler;
import dev.lu15.voicechat.network.minecraft.packets.clientbound.HandshakeAcknowledgePacket;
import dev.lu15.voicechat.network.minecraft.packets.serverbound.HandshakePacket;
import dev.lu15.voicechat.network.voice.encryption.AES;
import dev.lu15.voicechat.network.voice.packets.AuthenticatePacket;
import dev.lu15.voicechat.network.voice.packets.AuthenticationAcknowledgedPacket;
import dev.lu15.voicechat.network.voice.packets.MicrophonePacket;
import dev.lu15.voicechat.network.voice.packets.PlayerSoundPacket;
import dev.lu15.voicechat.network.voice.packets.YeaImHerePacket;
import dev.lu15.voicechat.network.voice.packets.YouHereBroPacket;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.NetworkBuffer;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.packet.server.common.PluginMessagePacket;
import net.minestom.testing.Env;
import net.minestom.testing.EnvTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@EnvTest
class VoiceChatE2ETest {

    private static final byte MAGIC_BYTE = (byte) 0xFF;

    @Test
    void testHandshakeUdpAuthAndProximityAudio(Env env) throws Exception {
        int voicePort = 24455;
        VoiceChat.builder("127.0.0.1", voicePort)
                .enable();

        // Give the virtual thread a moment to bind the UDP socket
        Thread.sleep(150);

        CountDownLatch joinedLatch = new CountDownLatch(2);
        MinecraftServer.getGlobalEventHandler().addListener(PlayerJoinVoiceChatEvent.class, e -> joinedLatch.countDown());

        Instance instance = env.createFlatInstance();
        var connA = env.createConnection(new GameProfile(UUID.randomUUID(), "Alice"));
        var connB = env.createConnection(new GameProfile(UUID.randomUUID(), "Bob"));
        Player alice = connA.connect(instance, new Pos(0, 40, 0));
        Player bob = connB.connect(instance, new Pos(3, 40, 0));

        var collectorA = connA.trackIncoming(PluginMessagePacket.class);
        var collectorB = connB.trackIncoming(PluginMessagePacket.class);

        MinecraftPacketHandler mcHandler = new MinecraftPacketHandler();

        // 1. Both clients send voicechat:request_secret (protocol version 18)
        byte[] reqBytes = encodeHandshake(18);
        MinecraftServer.getGlobalEventHandler().call(new PlayerPluginMessageEvent(alice, HandshakePacket.IDENTIFIER.asString(), reqBytes));
        MinecraftServer.getGlobalEventHandler().call(new PlayerPluginMessageEvent(bob, HandshakePacket.IDENTIFIER.asString(), reqBytes));

        PluginMessagePacket secretPktA = collectorA.collect().stream()
                .filter(p -> p.channel().equals(HandshakeAcknowledgePacket.IDENTIFIER.asString()))
                .findFirst().orElseThrow(() -> new AssertionError("Alice did not receive voicechat:secret"));
        PluginMessagePacket secretPktB = collectorB.collect().stream()
                .filter(p -> p.channel().equals(HandshakeAcknowledgePacket.IDENTIFIER.asString()))
                .findFirst().orElseThrow(() -> new AssertionError("Bob did not receive voicechat:secret"));

        HandshakeAcknowledgePacket ackA = (HandshakeAcknowledgePacket) mcHandler.read(secretPktA.channel(), secretPktA.data());
        HandshakeAcknowledgePacket ackB = (HandshakeAcknowledgePacket) mcHandler.read(secretPktB.channel(), secretPktB.data());
        assertNotNull(ackA);
        assertNotNull(ackB);
        assertEquals(voicePort, ackA.port());
        assertEquals(voicePort, ackB.port());

        InetAddress localhost = InetAddress.getByName("127.0.0.1");

        try (DatagramSocket sockA = new DatagramSocket();
             DatagramSocket sockB = new DatagramSocket()) {
            sockA.setSoTimeout(3000);
            sockB.setSoTimeout(3000);

            // 2. UDP Authenticate (0x5) -> AuthenticateAck (0x6)
            sendUdp(sockA, localhost, voicePort, alice.getUuid(), ackA.secret(), 0x5,
                    buf -> AuthenticatePacket.SERIALIZER.write(buf, new AuthenticatePacket(alice.getUuid(), ackA.secret())));
            assertEquals(0x6, readUdpPacketId(sockA, ackA.secret()));

            sendUdp(sockB, localhost, voicePort, bob.getUuid(), ackB.secret(), 0x5,
                    buf -> AuthenticatePacket.SERIALIZER.write(buf, new AuthenticatePacket(bob.getUuid(), ackB.secret())));
            assertEquals(0x6, readUdpPacketId(sockB, ackB.secret()));

            // 3. UDP ConnectionCheck (0x9) -> ConnectionCheckAck (0xA)
            sendUdp(sockA, localhost, voicePort, alice.getUuid(), ackA.secret(), 0x9,
                    buf -> YouHereBroPacket.SERIALIZER.write(buf, new YouHereBroPacket()));
            assertEquals(0xA, readUdpPacketId(sockA, ackA.secret()));

            sendUdp(sockB, localhost, voicePort, bob.getUuid(), ackB.secret(), 0x9,
                    buf -> YouHereBroPacket.SERIALIZER.write(buf, new YouHereBroPacket()));
            assertEquals(0xA, readUdpPacketId(sockB, ackB.secret()));

            assertTrue(joinedLatch.await(3, TimeUnit.SECONDS), "PlayerJoinVoiceChatEvent should fire for both players");

            // 4. Alice sends a MicrophonePacket (0x1) -> Bob receives PlayerSoundPacket (0x2)
            byte[] opusFrame = new byte[]{0x11, 0x22, 0x33, 0x44, 0x55, 0x66};
            sendUdp(sockA, localhost, voicePort, alice.getUuid(), ackA.secret(), 0x1,
                    buf -> MicrophonePacket.SERIALIZER.write(buf, new MicrophonePacket(opusFrame, 1L, false)));

            byte[] decryptedForBob;
            int pktId;
            NetworkBuffer bobBuf;
            do {
                decryptedForBob = readUdpDecrypted(sockB, ackB.secret());
                bobBuf = NetworkBuffer.wrap(decryptedForBob, 0, decryptedForBob.length);
                pktId = bobBuf.read(NetworkBuffer.BYTE) & 0xFF;
            } while (pktId == 0x8); // skip KeepAlivePacket if it arrived first
            assertEquals(0x2, pktId, "Bob should receive PlayerSoundPacket (0x2)");

            PlayerSoundPacket sound = PlayerSoundPacket.SERIALIZER.read(bobBuf);
            assertEquals(alice.getUuid(), sound.sender());
            assertArrayEquals(opusFrame, sound.data());
            assertEquals(1L, sound.sequenceNumber());
        }
    }

    private static byte[] encodeHandshake(int version) {
        NetworkBuffer buf = NetworkBuffer.resizableBuffer();
        HandshakePacket.SERIALIZER.write(buf, new HandshakePacket(version));
        byte[] out = new byte[(int) buf.writeIndex()];
        buf.copyTo(0, out, 0, out.length);
        return out;
    }

    private static void sendUdp(DatagramSocket socket, InetAddress addr, int port,
                                UUID playerUuid, UUID secret, int packetId,
                                java.util.function.Consumer<NetworkBuffer> writer) throws Exception {
        NetworkBuffer inner = NetworkBuffer.resizableBuffer();
        inner.write(NetworkBuffer.BYTE, (byte) packetId);
        writer.accept(inner);
        byte[] plain = new byte[(int) inner.writeIndex()];
        inner.copyTo(0, plain, 0, plain.length);

        byte[] encrypted = AES.encrypt(secret, plain);

        NetworkBuffer outer = NetworkBuffer.resizableBuffer();
        outer.write(NetworkBuffer.BYTE, MAGIC_BYTE);
        outer.write(NetworkBuffer.UUID, playerUuid);
        outer.write(NetworkBuffer.BYTE_ARRAY, encrypted);
        byte[] wire = new byte[(int) outer.writeIndex()];
        outer.copyTo(0, wire, 0, wire.length);

        socket.send(new DatagramPacket(wire, wire.length, addr, port));
    }

    private static int readUdpPacketId(DatagramSocket socket, UUID secret) throws Exception {
        int id;
        do {
            byte[] decrypted = readUdpDecrypted(socket, secret);
            id = decrypted[0] & 0xFF;
        } while (id == 0x8); // skip KeepAlivePacket
        return id;
    }

    private static byte[] readUdpDecrypted(DatagramSocket socket, UUID secret) throws Exception {
        byte[] buf = new byte[4096];
        DatagramPacket dp = new DatagramPacket(buf, buf.length);
        socket.receive(dp);

        NetworkBuffer outer = NetworkBuffer.wrap(dp.getData(), 0, dp.getLength());
        assertEquals(MAGIC_BYTE, outer.read(NetworkBuffer.BYTE));
        byte[] encrypted = outer.read(NetworkBuffer.BYTE_ARRAY);
        return AES.decrypt(secret, encrypted);
    }
}
