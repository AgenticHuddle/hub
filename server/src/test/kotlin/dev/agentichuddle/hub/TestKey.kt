package dev.agentichuddle.hub

import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

/** A headset's key pair, signing the way the headset does. */
class TestKey {

    private val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    val public: String = "ed25519:" + Base64.getEncoder().encodeToString(pair.public.encoded.takeLast(32).toByteArray())

    fun sign(nonce: String, name: String, url: String = URL): String {
        val signer = Signature.getInstance("Ed25519")
        signer.initSign(pair.private)
        signer.update("huddle-hello-v1\n$nonce\n$name\n$url".toByteArray())
        return Base64.getEncoder().encodeToString(signer.sign())
    }

    fun proof(name: String) = SignedHello(public, sign("n1", name), "n1")

    fun entry(owner: String, vararg names: String): String =
        """{"owner":"$owner","key":"$public","names":[${names.joinToString { "\"$it\"" }}]}"""

    companion object {
        const val URL = "ws://127.0.0.1:7350/huddle"
    }
}
