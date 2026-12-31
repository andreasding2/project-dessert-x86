// unpack_test.cpp: records copies into packed textures with many sizes, for run_unpack.py. The card is Mesa's stand-in, so nothing is drawn;
// what the driver says about its way (DESSERT_TEST in unpack_blocks.c) and its own assertions are the result.
#include <dlfcn.h>
#include <vulkan/vulkan.h>

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <vector>

static PFN_vkGetInstanceProcAddr get;
static VkInstance instance;
#define USE(name) auto name = reinterpret_cast<PFN_##name>(get(instance, #name))
#define CHECK(call) do { VkResult r = (call); if (r != VK_SUCCESS) { printf("FAILED %s: %d\n", #call, r); exit(1); } } while (0)

int main(int, char **argv) {
  void *driver = dlopen(argv[1], RTLD_NOW);
  if (!driver) { puts(dlerror()); return 1; }
  get = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(driver, "vk_icdGetInstanceProcAddr"));
  USE(vkCreateInstance);
  VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO}; app.apiVersion = VK_API_VERSION_1_3;
  VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO}; ici.pApplicationInfo = &app;
  CHECK(vkCreateInstance(&ici, nullptr, &instance));
  USE(vkEnumeratePhysicalDevices); USE(vkGetPhysicalDeviceProperties); USE(vkCreateDevice); USE(vkCreateBuffer); USE(vkCreateImage);
  USE(vkGetBufferMemoryRequirements); USE(vkGetImageMemoryRequirements); USE(vkAllocateMemory); USE(vkBindBufferMemory); USE(vkBindImageMemory);
  USE(vkCreateCommandPool); USE(vkAllocateCommandBuffers); USE(vkBeginCommandBuffer); USE(vkEndCommandBuffer); USE(vkCmdCopyBufferToImage);
  USE(vkDestroyImage); USE(vkFreeMemory); USE(vkResetCommandPool); USE(vkDestroyCommandPool); USE(vkDestroyDevice); USE(vkDestroyBuffer);
  USE(vkDestroyInstance); USE(vkGetPhysicalDeviceFormatProperties);
  uint32_t one = 1; VkPhysicalDevice pd;
  vkEnumeratePhysicalDevices(instance, &one, &pd);
  if (!one) { puts("FAILED: no card"); return 1; }
  VkPhysicalDeviceProperties prop; vkGetPhysicalDeviceProperties(pd, &prop); fprintf(stderr, "CARD %s\n", prop.deviceName);
  float prio = 1; VkDeviceQueueCreateInfo q{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO}; q.queueCount = 1; q.pQueuePriorities = &prio;
  VkDeviceCreateInfo dci{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO}; dci.queueCreateInfoCount = 1; dci.pQueueCreateInfos = &q;
  VkDevice dev; CHECK(vkCreateDevice(pd, &dci, nullptr, &dev));
  auto memory = [&](VkMemoryRequirements need) {
    VkMemoryAllocateInfo a{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO}; a.allocationSize = need.size; a.memoryTypeIndex = __builtin_ctz(need.memoryTypeBits);
    VkDeviceMemory m; CHECK(vkAllocateMemory(dev, &a, nullptr, &m)); return m;
  };
  VkBufferCreateInfo bci{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO}; bci.size = 16 << 20; bci.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
  VkBuffer buffer; CHECK(vkCreateBuffer(dev, &bci, nullptr, &buffer));
  VkMemoryRequirements need; vkGetBufferMemoryRequirements(dev, buffer, &need); VkDeviceMemory bm = memory(need); CHECK(vkBindBufferMemory(dev, buffer, bm, 0));
  VkCommandPoolCreateInfo pci{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO}; VkCommandPool pool; CHECK(vkCreateCommandPool(dev, &pci, nullptr, &pool));
  VkCommandBufferAllocateInfo cai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO}; cai.commandPool = pool; cai.commandBufferCount = 1;
  VkCommandBuffer cb; CHECK(vkAllocateCommandBuffers(dev, &cai, &cb));

  struct { const char *name; VkFormat format; uint32_t block; } kinds[] = {{"ASTC4", VK_FORMAT_ASTC_4x4_UNORM_BLOCK, 4}, {"ASTC8", VK_FORMAT_ASTC_8x8_SRGB_BLOCK, 8},
    {"ETC2", VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK, 4}, {"ETC2A", VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK, 4}};
  struct { uint32_t w, h; } sizes[] = {{1024, 1024}, {256, 64}, {1000, 1000}, {516, 516}, {300, 200}, {2044, 1020}, {132, 260}, {20, 12}};
  for (auto &k : kinds) {
    VkFormatProperties fp; vkGetPhysicalDeviceFormatProperties(pd, k.format, &fp);
    if (!(fp.optimalTilingFeatures & VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT)) { printf("FAILED: no %s\n", k.name); return 1; }
    for (auto &s : sizes) for (uint32_t layers : {1u, 6u}) for (bool part : {false, true}) {
      VkImageCreateInfo ci{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
      ci.imageType = VK_IMAGE_TYPE_2D; ci.format = k.format; ci.extent = {s.w, s.h, 1}; ci.arrayLayers = layers; ci.samples = VK_SAMPLE_COUNT_1_BIT;
      ci.mipLevels = 32 - __builtin_clz(std::max(s.w, s.h)); ci.usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
      VkImage image; CHECK(vkCreateImage(dev, &ci, nullptr, &image));
      vkGetImageMemoryRequirements(dev, image, &need); VkDeviceMemory im = memory(need); CHECK(vkBindImageMemory(dev, image, im, 0));
      VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO}; CHECK(vkBeginCommandBuffer(cb, &bi));
      for (uint32_t l = 0; l < ci.mipLevels; l++) {
        uint32_t w = std::max(s.w >> l, 1u), h = std::max(s.h >> l, 1u);
        uint32_t x = part ? w / 2 / k.block * k.block : 0, y = part ? h / 2 / k.block * k.block : 0;
        fprintf(stderr, "COPY %s %ux%u layers %u level %u at %u,%u\n", k.name, s.w, s.h, layers, l, x, y);
        VkBufferImageCopy r{}; r.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, l, 0, layers}; r.imageOffset = {int32_t(x), int32_t(y), 0}; r.imageExtent = {w - x, h - y, 1};
        vkCmdCopyBufferToImage(cb, buffer, image, VK_IMAGE_LAYOUT_GENERAL, 1, &r);
      }
      CHECK(vkEndCommandBuffer(cb)); CHECK(vkResetCommandPool(dev, pool, 0));
      vkDestroyImage(dev, image, nullptr); vkFreeMemory(dev, im, nullptr);
    }
  }
  vkDestroyBuffer(dev, buffer, nullptr); vkFreeMemory(dev, bm, nullptr); vkDestroyCommandPool(dev, pool, nullptr);
  vkDestroyDevice(dev, nullptr); vkDestroyInstance(instance, nullptr);
  puts("END");
}
