#!/usr/bin/env python3
"""patch_mesa.py -- change RADV, Mesa's driver for AMD graphics, for Android 17. Runs in Mesa's source folder, on unchanged files.

Video: SurfaceFlinger asks about buffers in the format YV12. RADV answers such questions itself and does not know that format; Mesa's shared
code does, and takes over when RADV's function is gone.

Protected memory: Android's allocator (minigbm) has none for AMD, so RADV must not offer any.

Two graphics queues: what draws apps and the desktop (Skia on Vulkan) wants two queues that can do graphics and aborts with RADV's one. The
hardware has one graphics ring for each amdgpu context. So the second queue gets a context of its own, and both use ring 0 of theirs; there is
no ring 1, and using it loses the device (seen by fukayatti/gbos-x86-port). A text in the driver tells hook.sh that it has the two queues;
with an older driver the desktop stays on OpenGL.

Vulkan version: with android-strict (Mesa's default for Android) RADV says 1.1, and Google's camera HAL needs 1.2. It is now what it is on Linux.

Textures of games (ASTC, ETC2; no AMD chip in a PC knows them, so RADV unpacks them): on Vega and older Ryzens (GFX9) a view of such a
texture misses the last column or row of blocks in some of its small sizes, and unpacking reads zeros there: thin magenta (ASTC) or black
(ETC2) lines. Mesa's copy functions know this and fetch those blocks one by one. So such a size is first copied to plain memory with them and
unpacked from there. Newer chips reach every block, but only through a view of one layer, so there layers are unpacked one at a time.
Seen by the LineageOS for PCs project (issues 571 and 643). Test: tools/vulkan-test/run_unpack.py.

The queues and the version are ideas of alesimula/project-churro and fukayatti/gbos-x86-port, who run both on Ryzen laptops.
"""
import pathlib

from mesa_edit import change, function

RADV = 'src/amd/vulkan/'

function(RADV + 'radv_android.c', 'radv_GetAndroidHardwareBufferPropertiesANDROID')

change(RADV + 'radv_physical_device.c',
       ('radv_supports_tmz = pdev->info.gfx_level >= GFX10 || pdev->info.family == CHIP_VEGA10;',
        'radv_supports_tmz = false; /* DESSERT: Android has no protected memory for AMD */'),
       # the graphics family is the only one with these flags
       ('''.queueFlags = gfx_flags | radv_queue_family_protected_flag(pdev, RADV_QUEUE_GENERAL),
            .queueCount = 1,''', '''.queueFlags = gfx_flags | radv_queue_family_protected_flag(pdev, RADV_QUEUE_GENERAL),
            .queueCount = 2, /* DESSERT: for Skia on Vulkan */'''),
       ('#include "radv_physical_device.h"\n', '''#include "radv_physical_device.h"

/* DESSERT: hook.sh looks for this text */
const char dessert_radv_marker[] __attribute__((used, retain)) = "DESSERT_RADV_GFX_QUEUES=2";
'''),
       ('#ifdef ANDROID_STRICT\n      .apiVersion', '#if 0 /* DESSERT: 1.3 for cards before GFX8, as on Linux */\n      .apiVersion'))

# Which ring a queue uses, and whether it has a context that has to be destroyed with it.
RING_OF = 'enum amd_ip_type radv_queue_ring(const struct radv_queue *queue);\n'
change(RADV + 'radv_queue.h', (RING_OF, RING_OF + '''
/* DESSERT: the graphics queues have a context each and use its only ring */
static inline int
radv_queue_ring_index(const struct radv_queue *queue)
{
   return queue->state.qf == RADV_QUEUE_GENERAL ? 0 : queue->vk.index_in_family;
}
'''))

RING = '.queue_index = queue->vk.index_in_family,', '.queue_index = radv_queue_ring_index(queue),'
WAIT = 'ring, queue->vk.index_in_family)', 'ring, radv_queue_ring_index(queue))'
change(RADV + 'tools/radv_debug_hang.c', (*WAIT, 2))
change(RADV + 'radv_queue.c', (*RING, 3),
       ('''   VkResult result = vk_queue_init(&queue->vk, &device->vk, create_info, idx);
   if (result != VK_SUCCESS)
      return result;
''', '''   /* DESSERT: a second graphics queue does not share the device's context */
   const bool own_ctx = queue->state.qf == RADV_QUEUE_GENERAL && idx > 0;
   VkResult result;
   if (own_ctx) {
      result = device->ws->ctx_create(device->ws, queue->priority, &queue->hw_ctx);
      if (result != VK_SUCCESS)
         return result;
   }

   result = vk_queue_init(&queue->vk, &device->vk, create_info, idx);
   if (result != VK_SUCCESS) {
      if (own_ctx)
         device->ws->ctx_destroy(queue->hw_ctx);
      return result;
   }
'''),
       ('''fail:
   vk_queue_finish(&queue->vk);
''', '''fail:
   vk_queue_finish(&queue->vk);
   if (own_ctx)
      device->ws->ctx_destroy(queue->hw_ctx);
'''),
       ('''   radv_queue_state_finish(&queue->state, device);
   vk_queue_finish(&queue->vk);
''', '''   radv_queue_state_finish(&queue->state, device);
   vk_queue_finish(&queue->vk);
   if (queue->state.qf == RADV_QUEUE_GENERAL && queue->vk.index_in_family > 0)
      device->ws->ctx_destroy(queue->hw_ctx); /* DESSERT: its own, see radv_queue_init */
'''))

# the version for Android goes, the one for Linux stays
change(RADV + 'radv_instance.h', ('#ifdef ANDROID_STRICT\n#define RADV_API_VERSION ', '#if 0 /* DESSERT */\n#define RADV_API_VERSION '))

# textures: see unpack_blocks.c
HERE = pathlib.Path(__file__).resolve().parent
META = RADV + 'meta/'
BLOCKS = (HERE / 'unpack_blocks.c').read_text()
LAYER_VIEW = (HERE / 'unpack_layer_view.c').read_text()
TO_IMAGE = 'void\nradv_meta_buffer_to_image_cs('
change(META + 'radv_meta_bufimage.c',
       ('#include "radv_entrypoints.h"\n', '#include "radv_cp_dma.h"\n#include "radv_entrypoints.h"\n'),
       # Mesa's own repair forgets blocks when the copied part does not start at column 0
       ('(coordY < hw_mip_extent.height) ? hw_mip_extent.width : 0;',
        '(coordY < hw_mip_extent.height) ? MAX2((int)hw_mip_extent.width - mip_offset.x, 0) : 0; /* DESSERT */'),
       (TO_IMAGE, BLOCKS + TO_IMAGE))
DECODE = 'void radv_meta_decode_astc(struct radv_cmd_buffer *cmd_buffer, struct radv_image *image, VkImageLayout layout,'
change(META + 'radv_meta.h', (DECODE, '''/* DESSERT: radv_meta_bufimage.c */
bool radv_dessert_blocks_out_of_reach(const struct radv_device *device, const struct radv_image *image, uint32_t level,
                                      const VkOffset3D *offset, const VkExtent3D *extent);
struct radv_image *radv_dessert_plain_blocks(struct radv_cmd_buffer *cmd_buffer, struct radv_image *image,
                                             VkImageLayout layout, VkFormat format, uint32_t level, uint32_t layer,
                                             const VkOffset3D *offset, const VkExtent3D *extent);
void radv_dessert_plain_blocks_finish(struct radv_device *device, struct radv_image *plain);

''' + DECODE))

# after this line the function knows which part of which layers is wanted
SANITIZED = '   offset = vk_image_sanitize_offset(&image->vk, offset);\n'


def layer_by_layer(packed, plain, decode):
    """packed and plain: the formats of a block and of a pixel"""
    return SANITIZED + '''
   /* DESSERT: see tools/radv-android/patch_mesa.py */
   if (radv_dessert_blocks_out_of_reach(device, image, subresource->mipLevel, &offset, &extent)) {
      const bool copy = radv_device_physical(device)->info.gfx_level == GFX9;

      for (uint32_t layer = base_slice; layer < base_slice + slice_count; layer++) {
         struct radv_image *from = image;
         struct radv_image_view src, dst;

         if (copy) {
            from = radv_dessert_plain_blocks(cmd_buffer, image, layout, PACKED, subresource->mipLevel, layer, &offset, &extent);
            if (!from)
               return;
         }
         dessert_layer_view(device, from, PACKED, VK_IMAGE_ASPECT_COLOR_BIT, VK_IMAGE_USAGE_2_SAMPLED_BIT_KHR,
                            copy ? 0 : subresource->mipLevel, copy ? 0 : layer, &src);
         dessert_layer_view(device, image, PLAIN, VK_IMAGE_ASPECT_PLANE_1_BIT, VK_IMAGE_USAGE_2_STORAGE_BIT_KHR,
                            subresource->mipLevel, layer, &dst);
         DECODE&(VkOffset3D){offset.x, offset.y, 0}, &(VkExtent3D){extent.width, extent.height, 1});
         radv_image_view_finish(&src);
         radv_image_view_finish(&dst);
         if (copy)
            radv_dessert_plain_blocks_finish(device, from);
      }
      return;
   }
'''.replace('PACKED', packed).replace('PLAIN', plain).replace('DECODE', decode)


# The shader takes the kind of texture from the picture with the blocks, which can be the plain one now.
change(META + 'radv_meta_astc_decode.c',
       ('VkFormat format = src_iview->image->vk.format;', 'VkFormat format = dst_iview->image->vk.format; /* DESSERT */'),
       ('(src_iview->image->vk.image_type == VK_IMAGE_TYPE_3D)', '(dst_iview->image->vk.image_type == VK_IMAGE_TYPE_3D)'),
       ('void\nradv_meta_decode_astc(', LAYER_VIEW + 'void\nradv_meta_decode_astc('),
       (SANITIZED, layer_by_layer('VK_FORMAT_R32G32B32A32_UINT', 'VK_FORMAT_R8G8B8A8_UINT',
                                  'decode_astc(cmd_buffer, &src, &dst, layout, ')))
change(META + 'radv_meta_etc_decode.c',
       ('src_iview->image->vk.format, src_iview->image->vk.image_type,', 'dst_iview->image->vk.format, dst_iview->image->vk.image_type,'),
       ('void\nradv_meta_decode_etc(', LAYER_VIEW + 'void\nradv_meta_decode_etc('),
       (SANITIZED, layer_by_layer('vk_texcompress_etc2_load_format(image->vk.format)', 'vk_texcompress_etc2_store_format(image->vk.format)',
                                  'decode_etc(cmd_buffer, &src, &dst, ')))
