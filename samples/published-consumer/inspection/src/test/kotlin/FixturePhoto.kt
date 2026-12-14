package dev.ai.elements.samples.inspection

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

/** JVM-only synthetic PNG. Verify that the bytes sent by the client are decodable. */
internal val fixturePng: String by lazy {
    val image = BufferedImage(128, 48, BufferedImage.TYPE_INT_RGB)
    val drawing = image.createGraphics()
    try {
        drawing.drawString("K22   8.1000", 8, 28)
    } finally {
        drawing.dispose()
    }
    val out = ByteArrayOutputStream()
    check(ImageIO.write(image, "png", out))
    val bytes = out.toByteArray()
    check(ImageIO.read(bytes.inputStream()).width == 128)
    Base64.getEncoder().encodeToString(bytes)
}
