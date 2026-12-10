import dev.kizuna.meridian.human.server.HumanContent;
import dev.kizuna.meridian.protocol.pb.AddonMessages.*;
import dev.kizuna.meridian.server.AddonRegistry;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueCatalog;
import dev.kizuna.meridian.technique.server.*;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 离线跑框架的目录整体校验：由 scripts/check_catalogs.sh 调用，参数是模板组文件和全部清单。 */
public final class CatalogCheck {
    public static void main(String[] a) throws Exception {
        var host = AddonHostProfile.newBuilder().setHostId("meridian:fabric").setApiVersion(1);
        for (String c : List.of(AddonRegistry.BODY_TEMPLATES, AddonRegistry.ORGAN_RECIPES, AddonRegistry.ORGAN_INTAKE, AddonRegistry.ACTIONS,
                AddonRegistry.TISSUE_RECOVERY, AddonRegistry.PASSIVE_QI_FLOW, AddonRegistry.OPENING_DEFINITIONS, AddonRegistry.OPENING_RUNTIME,
                AddonRegistry.ORGAN_ENDURANCE)) host.addCapabilities(c);
        var addons = AddonRegistry.load(AddonRegistration.newBuilder().setProtocolVersion(1).setHost(host).addBundles(HumanContent.bundle()).build());
        TechniqueTemplateGroups groups;
        try (InputStream in = new FileInputStream(a[0])) { groups = TechniqueTemplateGroups.load(addons, List.of(TemplateGroupSource.read(a[0], in))); }
        var all = new ArrayList<TechniqueCatalogSource>();
        for (int i = 1; i < a.length; i++) {
            String name = Path.of(a[i]).getFileName().toString();
            all.add(new TechniqueCatalogSource(name, addons, TechniqueCatalogManifest.parseText(name, Files.readString(Path.of(a[i])))));
        }
        // 书和卷可以分在两份清单里，所以只认整体结果；整体不过时逐份试一遍，把别的清单里的错也一次列出来。
        boolean passed = attempt("全部 " + all.size() + " 份清单", all, groups);
        if (!passed) {
            System.out.println("逐份试（书在别的清单里的会误报「书不存在」）：");
            for (var source : all) attempt(source.source(), List.of(source), groups);
        }
        System.exit(passed ? 0 : 1);
    }

    private static boolean attempt(String label, List<TechniqueCatalogSource> sources, TechniqueTemplateGroups groups) {
        try {
            TechniqueRegistry.loadSources(sources, groups);
            System.out.println("过：" + label);
            return true;
        } catch (RuntimeException error) {
            System.out.println("没过：" + label + "：" + error.getMessage());
            return false;
        }
    }
}
