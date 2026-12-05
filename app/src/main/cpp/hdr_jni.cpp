#include <jni.h>
#include <cmath>
#include <cstdint>
#include "ultrahdr_api.h"

namespace {
void fail(JNIEnv* env, const char* message) {
    jclass type=env->FindClass("java/io/IOException");
    if (type != nullptr) env->ThrowNew(type,message);
}
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_ch_lkmc_shutterweave_export_UltraHdrCodec_encodeNative(JNIEnv* env, jclass, jbyteArray base,
                                                         jobject half, jint width, jint height,
                                                         jfloat displayBoost) {
    if (!base || !half || width<=0 || height<=0 || !std::isfinite(displayBoost) || displayBoost<=1.0f || displayBoost>49.0f ||
        static_cast<int64_t>(width)*height>2000000 || env->GetArrayLength(base)>16*1024*1024) {
        fail(env,"Invalid or oversized codec input"); return nullptr;
    }
    void* pixels=env->GetDirectBufferAddress(half);
    jlong capacity=env->GetDirectBufferCapacity(half);
    if (!pixels || capacity<static_cast<int64_t>(width)*height*8) { fail(env,"HDR intent must be a full direct RGBA half-float buffer"); return nullptr; }
    jbyte* baseBytes=env->GetByteArrayElements(base,nullptr);
    if (!baseBytes) return nullptr;
    uhdr_codec_private_t* encoder=uhdr_create_encoder();
    if (!encoder) { env->ReleaseByteArrayElements(base,baseBytes,JNI_ABORT); fail(env,"Could not create Ultra HDR encoder"); return nullptr; }
    uhdr_raw_image_t hdr{}; hdr.fmt=UHDR_IMG_FMT_64bppRGBAHalfFloat; hdr.cg=UHDR_CG_BT_709; hdr.ct=UHDR_CT_LINEAR; hdr.range=UHDR_CR_FULL_RANGE;
    hdr.w=width; hdr.h=height; hdr.planes[0]=pixels; hdr.stride[0]=width;
    uhdr_compressed_image_t sdr{}; sdr.data=baseBytes; sdr.data_sz=env->GetArrayLength(base); sdr.capacity=sdr.data_sz;
    sdr.cg=UHDR_CG_BT_709; sdr.ct=UHDR_CT_UNSPECIFIED; sdr.range=UHDR_CR_UNSPECIFIED;
    uhdr_error_info_t status=uhdr_enc_set_raw_image(encoder,&hdr,UHDR_HDR_IMG);
    if(status.error_code==UHDR_CODEC_OK) status=uhdr_enc_set_compressed_image(encoder,&sdr,UHDR_SDR_IMG);
    if(status.error_code==UHDR_CODEC_OK) status=uhdr_enc_set_using_multi_channel_gainmap(encoder,0);
    if(status.error_code==UHDR_CODEC_OK) status=uhdr_enc_set_target_display_peak_brightness(encoder,displayBoost*203.0f);
    if(status.error_code==UHDR_CODEC_OK) status=uhdr_enc_set_min_max_content_boost(encoder,1.0f,displayBoost);
    if(status.error_code==UHDR_CODEC_OK) status=uhdr_encode(encoder);
    jbyteArray output=nullptr;
    if(status.error_code==UHDR_CODEC_OK) {
        uhdr_compressed_image_t* encoded=uhdr_get_encoded_stream(encoder);
        if(encoded && encoded->data && encoded->data_sz<=32*1024*1024) {
            output=env->NewByteArray(static_cast<jsize>(encoded->data_sz));
            if(output) env->SetByteArrayRegion(output,0,static_cast<jsize>(encoded->data_sz),static_cast<const jbyte*>(encoded->data));
        } else fail(env,"Ultra HDR output unavailable or oversized");
    } else fail(env,status.has_detail ? status.detail : "Ultra HDR encoding failed");
    uhdr_release_encoder(encoder); env->ReleaseByteArrayElements(base,baseBytes,JNI_ABORT);
    return output;
}
