/* unpack_blocks.c: added to Mesa's radv_meta_bufimage.c by patch_mesa.py, which says why. */

/* build.sh looks for this text */
const char dessert_radv_unpack_marker[] __attribute__((used, retain)) = "DESSERT_RADV_UNPACK=1";

/* Does unpacking this part of a texture need blocks that a view of all layers cannot reach? */
bool
radv_dessert_blocks_out_of_reach(const struct radv_device *device, const struct radv_image *image, uint32_t level,
                                 const VkOffset3D *offset, const VkExtent3D *extent)
{
   const struct radeon_info *info = &radv_device_physical(device)->info;
   const struct radeon_surf *surf = &image->planes[0].surface;

   if (info->gfx_level < GFX9 || info->gfx_level >= GFX12 || image->vk.image_type != VK_IMAGE_TYPE_2D ||
       image->vk.mip_levels == 1)
      return false;

   const uint32_t right = DIV_ROUND_UP(offset->x + extent->width, vk_format_get_blockwidth(image->vk.format));
   const uint32_t bottom = DIV_ROUND_UP(offset->y + extent->height, vk_format_get_blockheight(image->vk.format));

#ifdef DESSERT_TEST
   fprintf(stderr, "REACH %ux%u of %ux%u\n", u_minify(surf->u.gfx9.base_mip_width, level),
           u_minify(surf->u.gfx9.base_mip_height, level), right, bottom);
#endif
   return u_minify(surf->u.gfx9.base_mip_width, level) < right || u_minify(surf->u.gfx9.base_mip_height, level) < bottom;
}

/* For GFX9: one layer of one size of a packed texture, from its corner to the end of the wanted part, as a plain picture with
 * a pixel for each block. The memory is the command buffer's. NULL: no memory, and the command buffer has the error. */
struct radv_image *
radv_dessert_plain_blocks(struct radv_cmd_buffer *cmd_buffer, struct radv_image *image, VkImageLayout layout,
                          VkFormat format, uint32_t level, uint32_t layer, const VkOffset3D *offset,
                          const VkExtent3D *extent)
{
   struct radv_device *device = radv_cmd_buffer_device(cmd_buffer);
   const VkExtent3D blocks = {
      .width = DIV_ROUND_UP(offset->x + extent->width, vk_format_get_blockwidth(image->vk.format)),
      .height = DIV_ROUND_UP(offset->y + extent->height, vk_format_get_blockheight(image->vk.format)),
      .depth = 1,
   };
   const VkImageCreateInfo info = {
      .sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
      .imageType = VK_IMAGE_TYPE_2D,
      .format = format,
      .extent = blocks,
      .mipLevels = 1,
      .arrayLayers = 1,
      .samples = VK_SAMPLE_COUNT_1_BIT,
      .tiling = VK_IMAGE_TILING_LINEAR,
      .usage = VK_IMAGE_USAGE_SAMPLED_BIT,
   };
   VkImage handle;
   const VkResult result =
      radv_image_create(radv_device_to_handle(device), &(struct radv_image_create_info){.vk_info = &info},
                        &device->meta_state.alloc, &handle, true);
   if (result != VK_SUCCESS) {
      vk_command_buffer_set_error(&cmd_buffer->vk, result);
      return NULL;
   }

   struct radv_image *plain = radv_image_from_handle(handle);
   const struct radeon_surf *surf = &plain->planes[0].surface;
   unsigned at;
   void *map;
   if (!radv_cmd_buffer_upload_alloc_aligned(cmd_buffer, plain->size, MAX2(plain->alignment, 256), &at, &map)) {
      radv_DestroyImage(radv_device_to_handle(device), handle, &device->meta_state.alloc);
      return NULL;
   }
   plain->bindings[0].bo = cmd_buffer->upload.upload_bo;
   plain->bindings[0].addr = radv_buffer_get_va(cmd_buffer->upload.upload_bo) + at;
   plain->bindings[0].range = plain->size;

   struct radv_meta_blit2d_surf from = {
      .format = format,
      .bs = vk_format_get_blocksize(format),
      .level = level,
      .layer = layer,
      .image = image,
      .aspect_mask = VK_IMAGE_ASPECT_COLOR_BIT,
      .current_layout = layout,
   };
   struct radv_meta_blit2d_buffer to = {
      .addr = plain->bindings[0].addr,
      .size = plain->size,
      .offset = surf->u.gfx9.offset[0],
      .pitch = surf->u.gfx9.pitch[0],
      .format = format,
      .copy_flags = radv_get_copy_flags_from_bo(plain->bindings[0].bo),
   };
   radv_cp_dma_wait_for_idle(cmd_buffer);
   radv_meta_image_to_buffer(cmd_buffer, &from, &to, &(VkOffset3D){0}, &blocks);
   /* A shader wrote it and, for the blocks out of reach, the command processor. Both have to be done. */
   radv_cp_dma_wait_for_idle(cmd_buffer);
   cmd_buffer->state.flush_bits |= AC_BARRIER_SYNC_CS | AC_BARRIER_INV_L2 | AC_BARRIER_INV_VMEM;
#ifdef DESSERT_TEST
   fprintf(stderr, "PLAIN level %u layer %u blocks %ux%u pitch %u bytes %u\n", level, layer, blocks.width, blocks.height,
           to.pitch, (unsigned)plain->size);
#endif
   return plain;
}

/* The memory stays with the command buffer. */
void
radv_dessert_plain_blocks_finish(struct radv_device *device, struct radv_image *plain)
{
   memset(plain->bindings, 0, sizeof(plain->bindings));
   radv_DestroyImage(radv_device_to_handle(device), radv_image_to_handle(plain), &device->meta_state.alloc);
}

