package io.github.zatcakotlin.spring

import io.github.zatcakotlin.api.Credentials
import io.github.zatcakotlin.api.Environment
import io.github.zatcakotlin.qr.QrLayout
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.core.io.Resource
import java.time.Duration

@ConfigurationProperties(prefix = "zatca")
public class ZatcaProperties {
    public var environment: Environment = Environment.SANDBOX
    public var baseUrl: String? = null
    public var language: String = "en"
    public var connectTimeout: Duration = Duration.ofSeconds(10)
    public var timeout: Duration = Duration.ofSeconds(60)
    public var qrLayout: QrLayout = QrLayout.STANDARD
    public var credentials: CredentialsProperties = CredentialsProperties()
    public var signing: SigningProperties = SigningProperties()

    public class CredentialsProperties {
        public var compliance: Secret = Secret()
        public var production: Secret = Secret()
    }

    public class Secret {
        public var binarySecurityToken: String? = null
        public var secret: String? = null

        public fun toCredentials(): Credentials? {
            val token = binarySecurityToken
            val value = secret
            return if (token.isNullOrBlank() || value.isNullOrBlank()) null else Credentials(token, value)
        }
    }

    public class SigningProperties {
        public var privateKeyLocation: Resource? = null
        public var certificateLocation: Resource? = null
    }

    public fun complianceCredentials(): Credentials? = credentials.compliance.toCredentials()

    public fun productionCredentials(): Credentials? = credentials.production.toCredentials()
}
