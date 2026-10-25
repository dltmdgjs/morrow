package com.example.myserver.service.community;

import com.example.myserver.exception.ApiException;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/** Decode bounded raster pixels and re-encode; never retain the user's original metadata. */
@Component
public class CommunityImageSanitizer {
    public static final int MAX_INPUT=5*1024*1024,MAX_OUTPUT=3*1024*1024;
    private final Semaphore decoders=new Semaphore(2);
    public byte[] sanitize(MultipartFile upload){
        if(upload==null)return null;
        if(upload.isEmpty() || upload.getSize()>MAX_INPUT)throw invalid();
        if(!decoders.tryAcquire())throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"사진을 처리 중이에요. 잠시 후 다시 시도해 주세요.");
        try(var in=ImageIO.createImageInputStream(new ByteArrayInputStream(upload.getBytes()))){
            if(in==null)throw invalid();
            var readers=ImageIO.getImageReaders(in);if(!readers.hasNext())throw invalid();
            var reader=readers.next();
            try{
                String format=reader.getFormatName().toLowerCase(Locale.ROOT);
                if(!format.equals("jpeg")&&!format.equals("jpg")&&!format.equals("png"))throw invalid();
                reader.setInput(in,true,true);
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width<1||height<1||width>4096||height>4096)throw invalid();
                BufferedImage original=reader.read(0);
                if(original==null)throw invalid();
                double scale=Math.min(1d,1600d/Math.max(width,height));
                BufferedImage clean=new BufferedImage(Math.max(1,(int)(width*scale)),Math.max(1,(int)(height*scale)),BufferedImage.TYPE_INT_RGB);
                var canvas=clean.createGraphics();
                try{canvas.setColor(Color.WHITE);canvas.fillRect(0,0,clean.getWidth(),clean.getHeight());canvas.drawImage(original,0,0,clean.getWidth(),clean.getHeight(),null);}finally{canvas.dispose();original.flush();}
                var output=new ByteArrayOutputStream();
                try{if(!ImageIO.write(clean,"jpeg",output))throw invalid();}finally{clean.flush();}
                byte[] bytes=output.toByteArray();if(bytes.length==0||bytes.length>MAX_OUTPUT)throw invalid();return bytes;
            }finally{reader.dispose();}
        }catch(ApiException known){throw known;}catch(Exception malformed){throw invalid();}finally{decoders.release();}
    }
    private static ApiException invalid(){return new ApiException(HttpStatus.BAD_REQUEST,"사진은 5MB 이하의 JPEG·PNG로 선택해 주세요. 가로·세로는 각각 4096px 이하여야 해요.");}
}
