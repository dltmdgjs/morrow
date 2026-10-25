package com.example.myserver.service.community;

import static org.assertj.core.api.Assertions.*;
import com.example.myserver.exception.ApiException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class CommunityImageSanitizerTest {
    private final CommunityImageSanitizer sanitizer=new CommunityImageSanitizer();
    @Test void optionalPhotoMayBeAbsent(){assertThat(sanitizer.sanitize(null)).isNull();}
    @Test void imageStorageDeclaresTheLargeBinaryTypeValidatedAgainstMySql()throws Exception{
        var field=com.example.myserver.domain.community.CommunityImage.class.getDeclaredField("bytes");
        assertThat(field.getAnnotation(org.hibernate.annotations.JdbcTypeCode.class).value()).isEqualTo(org.hibernate.type.SqlTypes.LONGVARBINARY);
        assertThat(field.getAnnotation(jakarta.persistence.Column.class).columnDefinition()).isEqualTo("longblob");
        assertThat(field.getAnnotation(jakarta.persistence.Lob.class)).isNull();
    }
    @Test void decodedPixelsAreReencodedAsBoundedJpegWithoutOriginalMetadataOrTrailingData()throws Exception{
        byte[] original=picture(20,10,"png");byte[] secret="PRIVATE_GPS_EXIF_TRAILER".getBytes(StandardCharsets.UTF_8);
        byte[] withTrailer=new byte[original.length+secret.length];System.arraycopy(original,0,withTrailer,0,original.length);System.arraycopy(secret,0,withTrailer,original.length,secret.length);
        byte[] output=sanitizer.sanitize(upload(withTrailer));
        assertThat(output[0]).isEqualTo((byte)0xff);assertThat(output[1]).isEqualTo((byte)0xd8);
        assertThat(new String(output,StandardCharsets.ISO_8859_1)).doesNotContain("PRIVATE_GPS_EXIF_TRAILER");
        var image=ImageIO.read(new ByteArrayInputStream(output));assertThat(image.getWidth()).isEqualTo(20);assertThat(image.getHeight()).isEqualTo(10);
    }
    @Test void largeAllowedImagesAreResizedToAtMostSixteenHundredPixels()throws Exception{
        byte[] output=sanitizer.sanitize(upload(picture(3000,1000,"png")));
        var image=ImageIO.read(new ByteArrayInputStream(output));assertThat(image.getWidth()).isEqualTo(1600);assertThat(image.getHeight()).isEqualTo(533);
    }
    @Test void transparentPixelsAreFlattenedOntoWhite()throws Exception{
        var transparent=new BufferedImage(2,2,BufferedImage.TYPE_INT_ARGB);var bytes=new ByteArrayOutputStream();ImageIO.write(transparent,"png",bytes);
        var image=ImageIO.read(new ByteArrayInputStream(sanitizer.sanitize(upload(bytes.toByteArray()))));
        assertThat(image.getRGB(0,0)&0xffffff).isEqualTo(0xffffff);
    }
    @Test void emptyOversizedUnsupportedAndMalformedUploadsFailClosed()throws Exception{
        for(byte[] invalid:new byte[][]{new byte[0],new byte[CommunityImageSanitizer.MAX_INPUT+1],"<html>not a photo</html>".getBytes(StandardCharsets.UTF_8),picture(8,8,"gif"),picture(4097,1,"png")})
            assertThatThrownBy(()->sanitizer.sanitize(upload(invalid))).isInstanceOf(ApiException.class);
    }
    private static byte[] picture(int width,int height,String format)throws Exception{var image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);var bytes=new ByteArrayOutputStream();assertThat(ImageIO.write(image,format,bytes)).isTrue();image.flush();return bytes.toByteArray();}
    private static MockMultipartFile upload(byte[] bytes){return new MockMultipartFile("image","photo.jpg","image/jpeg",bytes);}
}
