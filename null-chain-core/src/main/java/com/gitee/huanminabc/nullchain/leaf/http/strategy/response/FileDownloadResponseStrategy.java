package com.gitee.huanminabc.nullchain.leaf.http.strategy.response;

import com.gitee.huanminabc.nullchain.enums.OkHttpResponseEnum;
import com.gitee.huanminabc.nullchain.leaf.http.OkHttpBuild;
import com.gitee.huanminabc.nullchain.leaf.http.strategy.ResponseStrategy;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 文件下载响应处理策略
 * 
 * <p>处理HTTP响应为文件下载，将响应内容保存到指定文件路径。
 * 适用于下载文件、图片、文档等二进制内容。</p>
 * 
 * @author huanmin
 * @since 1.1.2
 */
public class FileDownloadResponseStrategy implements ResponseStrategy {
    
    @Override
    public Object handle(String url, OkHttpClient okHttpClient, Request.Builder request, int retryCount, long retryInterval, Object... params) {
        // 参数已在调用方校验，直接使用
        String filePath = String.valueOf(params[0]);
        
        return OkHttpBuild.retry(url, request, retryCount, retryInterval, () -> {
            try (Response response = okHttpClient.newCall(request.build()).execute()) {
                OkHttpBuild.checkResponseStatus(response);
                return OkHttpBuild.downloadOnce(response, filePath);
            }
        });
    }
    
    @Override
    public boolean supports(OkHttpResponseEnum type) {
        return type == OkHttpResponseEnum.FILE_DOWNLOAD;
    }
}

