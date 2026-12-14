package kapi.core.pro
import org.junit.Test
import org.junit.Assert.*
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
class ProLicenseTest {
    private val pair=KeyPairGenerator.getInstance("EC").apply {initialize(256)}.generateKeyPair()
    private val public=Base64.getEncoder().encodeToString(pair.public.encoded)
    private fun signed(payload: String): String {val data=payload.toByteArray();val s=Signature.getInstance("SHA256withECDSA").run {initSign(pair.private);update(data);sign()};val b=Base64.getUrlEncoder().withoutPadding();return "GZ1."+b.encodeToString(data)+"."+b.encodeToString(s)}
    private val body="""{"product":"guizhang-pro","permanent":true,"id":"license-123","holder":"buyer"}"""
    @Test fun acceptsOnlyAuthenticPermanentSoftwareLicense() {assertEquals(ProLicenseInfo("license-123","buyer"),ProLicense.verify(signed(body),public))}
    @Test fun rejectsTamperedPayload() {val code=signed(body);val parts=code.split('.');val altered=Base64.getUrlEncoder().withoutPadding().encodeToString(body.replace("buyer","other").toByteArray());assertNull(ProLicense.verify("GZ1.$altered.${parts[2]}",public))}
    @Test fun rejectsAnotherProduct() {assertNull(ProLicense.verify(signed(body.replace("guizhang-pro","other-product")),public))}
    @Test fun rejectsNonPermanentLicense() {assertNull(ProLicense.verify(signed(body.replace("true","false")),public))}
    @Test fun rejectsDifferentIssuer() {assertNull(ProLicense.verify(signed(body)))}
    @Test fun rejectsMalformedAndOversizedCodes() {for(code in listOf("", "paid=true", "GZ1.no.no", "x".repeat(5000))) assertNull(ProLicense.verify(code,public))}
    @Test fun operatorPublicKeyUsesAndroidCompatibleNamedP256Encoding() {assertEquals(91,Base64.getDecoder().decode(ProLicense.PUBLIC_KEY).size);assertNotNull(java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(Base64.getDecoder().decode(ProLicense.PUBLIC_KEY))))}

    @Test fun rejectsSignedButIncorrectValueTypes() {
        for(value in listOf(body.replace("\"license-123\"","12345678"),body.replace("\"buyer\"","123"),body.replace("true","\"true\""))) assertNull(ProLicense.verify(signed(value),public))
    }
}
