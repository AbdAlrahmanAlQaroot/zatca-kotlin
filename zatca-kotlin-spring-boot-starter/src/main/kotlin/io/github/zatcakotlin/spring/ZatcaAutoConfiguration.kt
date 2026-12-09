package io.github.zatcakotlin.spring

import io.github.zatcakotlin.api.FatooraClient
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import java.net.http.HttpClient

@AutoConfiguration
@EnableConfigurationProperties(ZatcaProperties::class)
public class ZatcaAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public fun fatooraClient(properties: ZatcaProperties): FatooraClient {
        val httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout).build()
        val baseUrl = properties.baseUrl
        return if (baseUrl.isNullOrBlank()) {
            FatooraClient(properties.environment, properties.language, httpClient, properties.timeout)
        } else {
            FatooraClient(baseUrl, properties.language, httpClient, properties.timeout)
        }
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "zatca.signing", name = ["private-key-location", "certificate-location"])
    public fun zatcaInvoiceSigner(properties: ZatcaProperties): ZatcaInvoiceSigner {
        val keyLocation = requireNotNull(properties.signing.privateKeyLocation)
        val certLocation = requireNotNull(properties.signing.certificateLocation)
        val key = keyLocation.inputStream.use { KeyMaterial.privateKey(String(it.readBytes(), Charsets.UTF_8)) }
        val certificate = certLocation.inputStream.use { KeyMaterial.certificate(String(it.readBytes(), Charsets.UTF_8)) }
        return ZatcaInvoiceSigner(key, certificate, properties.qrLayout)
    }
}
