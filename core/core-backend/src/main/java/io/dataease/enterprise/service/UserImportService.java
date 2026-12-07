package io.dataease.enterprise.service;

import io.dataease.api.permissions.user.dto.UserCreator;
import io.dataease.api.permissions.user.vo.UserImportVO;
import io.dataease.api.permissions.user.vo.UserCredentialVO;
import io.dataease.excel.*;
import io.dataease.standalone.StandalonePaths;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

@Service
public class UserImportService {
    private static final long MAX_SIZE = 10 * 1024 * 1024L;
    private static final int MAX_ROWS = 10_000;
    private final UserService users;

    public UserImportService(UserService users) { this.users = users; }

    public void writeTemplate(HttpServletResponse response) {
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=user-import-template.csv");
        try {
            response.getOutputStream().write(("\uFEFFaccount,name,email,phonePrefix,phone,defaultOid,roleIds,enable\n"
                    + "demo,示例用户,demo@example.com,+86,13800000000,1,,true\n")
                    .getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("无法输出用户导入模板", e);
        }
    }

    public UserImportVO importUsers(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("导入文件不能为空");
        if (file.getSize() > MAX_SIZE) throw new IllegalArgumentException("导入文件不能超过10MB");
        List<Map<String,String>> rows = read(file);
        List<String> errors = new ArrayList<>();
        List<UserCredentialVO> credentials = new ArrayList<>();
        int success = 0;
        for (int i=0; i<rows.size(); i++) {
            try {
                credentials.add(users.create(toCreator(rows.get(i))));
                success++;
            } catch (RuntimeException e) {
                errors.add((i + 2) + "," + csv(e.getMessage()));
            }
        }
        String key = errors.isEmpty() ? null : saveErrors(errors);
        return new UserImportVO(key, success, errors.size(), List.copyOf(credentials));
    }

    public void writeErrors(String key, HttpServletResponse response) {
        Path file = errorPath(key);
        if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException("导入失败记录不存在");
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=user-import-errors.csv");
        try (var stream=Files.newInputStream(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)) { stream.transferTo(response.getOutputStream()); }
        catch (IOException e) { throw new IllegalStateException("无法输出导入失败记录", e); }
    }

    public void clearErrors(String key) {
        try { Files.deleteIfExists(errorPath(key)); }
        catch (IOException e) { throw new IllegalStateException("无法清理导入失败记录", e); }
    }

    private List<Map<String,String>> read(MultipartFile file) {
        String name = StringUtils.defaultString(file.getOriginalFilename()).toLowerCase(Locale.ROOT);
        try (InputStream in = file.getInputStream()) {
            if (name.endsWith(".csv")) return readCsv(in);
            if (name.endsWith(".xls") || name.endsWith(".xlsx")) return readExcel(in);
            throw new IllegalArgumentException("仅支持CSV、XLS、XLSX");
        } catch (IOException e) { throw new IllegalStateException("读取导入文件失败", e); }
    }

    private List<Map<String,String>> readCsv(InputStream in) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null) return List.of();
            List<String> headers = parseCsv(headerLine.replace("\uFEFF", ""));
            List<Map<String,String>> rows = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                List<String> values = parseCsv(line);
                Map<String,String> row = row(headers, values);
                if (row.values().stream().anyMatch(StringUtils::isNotBlank)) {
                    if (rows.size() >= MAX_ROWS) throw new IllegalArgumentException("导入文件不能超过10000条有效记录");
                    rows.add(row);
                }
            }
            return rows;
        }
    }

    private List<Map<String,String>> readExcel(InputStream in) {
        List<Map<String,String>> rows = new ArrayList<>();
        Map<Integer,String> headers = new LinkedHashMap<>();
        ExcelIO.read(in, new ExcelReadOptions().setHeadRowNumber(1), new ExcelReadHandler() {
            @Override public void onHeader(Map<Integer, ExcelCell> cells) {
                cells.forEach((column, cell) -> headers.put(column, normalize(cellValue(cell))));
            }
            @Override public void onRow(int rowIndex, Map<Integer, ExcelCell> cells) {
                Map<String,String> row = new LinkedHashMap<>();
                headers.forEach((column, header) -> {
                    if (StringUtils.isNotBlank(header)) row.put(header, cellValue(cells.get(column)));
                });
                if (row.values().stream().anyMatch(StringUtils::isNotBlank)) {
                    if (rows.size() >= MAX_ROWS) throw new IllegalArgumentException("导入文件不能超过10000条有效记录");
                    rows.add(row);
                }
            }
        });
        return rows;
    }

    private UserCreator toCreator(Map<String,String> row) {
        UserCreator creator = new UserCreator();
        creator.setAccount(required(value(row,"account","账号","用户名"), "账号不能为空"));
        creator.setName(StringUtils.defaultIfBlank(value(row,"name","姓名","名称"), creator.getAccount()));
        creator.setEmail(value(row,"email","邮箱"));
        creator.setPhonePrefix(value(row,"phoneprefix","电话前缀"));
        creator.setPhone(value(row,"phone","电话","手机号"));
        String oid=value(row,"defaultoid","组织id","组织ID","oid");
        if (StringUtils.isNotBlank(oid)) creator.setDefaultOid(Long.valueOf(oid));
        creator.setRoleIds(ids(value(row,"roleids","角色id","角色ID")));
        String enabled=value(row,"enable","状态","启用");
        creator.setEnable(StringUtils.isBlank(enabled)||!("false".equalsIgnoreCase(enabled)||"0".equals(enabled)||"否".equals(enabled)||"禁用".equals(enabled)));
        return creator;
    }

    private Map<String,String> row(List<String> headers,List<String> values) {
        Map<String,String> result=new LinkedHashMap<>();
        for(int i=0;i<headers.size();i++){String key=normalize(headers.get(i));if(!key.isBlank())result.put(key,i<values.size()?values.get(i).trim():"");}
        return result;
    }
    private List<String> parseCsv(String line) {
        List<String> result=new ArrayList<>();StringBuilder value=new StringBuilder();boolean quoted=false;
        for(int i=0;i<line.length();i++){char ch=line.charAt(i);if(ch=='"'){if(quoted&&i+1<line.length()&&line.charAt(i+1)=='"'){value.append('"');i++;}else quoted=!quoted;}else if(ch==','&&!quoted){result.add(value.toString());value.setLength(0);}else value.append(ch);}
        result.add(value.toString());return result;
    }
    private String value(Map<String,String> row,String...keys){for(String key:keys){String v=row.get(normalize(key));if(StringUtils.isNotBlank(v))return v.trim();}return null;}
    private String normalize(String v){return StringUtils.defaultString(v).replace("\uFEFF","").trim().toLowerCase(Locale.ROOT);}
    private String cellValue(ExcelCell cell){return cell==null?"":StringUtils.defaultString(cell.getStringValue());}
    private List<Long> ids(String value){if(StringUtils.isBlank(value))return List.of();List<Long> ids=new ArrayList<>();for(String item:value.split("[,;，；\\s]+"))ids.add(Long.valueOf(item));return ids;}
    private String required(String value,String message){if(StringUtils.isBlank(value))throw new IllegalArgumentException(message);return value.trim();}
    private String saveErrors(List<String> errors) {
        String key=UUID.randomUUID().toString();
        Path file=errorPath(key);
        try{Files.createDirectories(file.getParent());List<String> lines=new ArrayList<>();lines.add("row,error");lines.addAll(errors);Files.write(file,lines,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}
        catch(IOException e){throw new IllegalStateException("无法保存导入失败记录",e);}
        return key;
    }
    private Path errorPath(String key) {
        if(key==null||!key.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw new IllegalArgumentException("非法记录标识");
        var actor=io.dataease.enterprise.security.EnterpriseIdentityContext.require();
        if(actor.userId()==null||actor.organizationId()==null)throw new SecurityException("Invalid import scope");
        return StandalonePaths.home().resolve("data/temp/user-import-"+actor.userId()+"-"+actor.organizationId()+"-"+key+".csv").normalize();
    }
    static String csv(String value){
        String v=StringUtils.defaultString(value);
        String trimmed=v.stripLeading();
        if(!trimmed.isEmpty()&&"=+-@".indexOf(trimmed.charAt(0))>=0||v.startsWith("\t")||v.startsWith("\r")||v.startsWith("\n"))v="'"+v;
        return "\""+v.replace("\"","\"\"")+"\"";
    }
}
