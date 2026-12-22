package com.akizawa.inventory;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Small application: HTTP handlers, explicit SQL, and transaction boundaries in one place. */
@RestController
@RequestMapping("/api")
public class InventoryController implements ApplicationRunner {
    private final JdbcTemplate db;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    private final String initialPassword;
    private final int restoreDays;
    private static final List<String> PERMISSIONS = List.of(
        "users", "permissions", "products", "submit", "approve", "delete", "restore", "focus", "view", "logs");
    private static final List<String> ROLES = List.of("ADMIN", "REVIEWER", "WAREHOUSE");

    public InventoryController(JdbcTemplate db,
            @Value("${inventory.admin-password}") String password,
            @Value("${inventory.restore-days}") int restoreDays) {
        this.db = db;
        this.initialPassword = password;
        this.restoreDays = restoreDays;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (db.queryForObject("SELECT COUNT(*) FROM roles", Long.class) > 0) return;
        require(initialPassword.length() >= 12, "ADMIN_PASSWORD must have at least 12 characters");
        for (String role : ROLES) db.update("INSERT INTO roles(name) VALUES (?)", role);
        grant("ADMIN", PERMISSIONS);
        grant("REVIEWER", List.of("approve", "focus", "view", "logs"));
        grant("WAREHOUSE", List.of("products", "submit", "view", "delete", "restore"));
        db.update("INSERT INTO users(username,password,role) VALUES (?,?,?)",
            "admin", passwords.encode(initialPassword), "ADMIN");
    }

    private void grant(String role, List<String> permissions) {
        for (String permission : permissions)
            db.update("INSERT INTO role_permissions(role,permission) VALUES (?,?)", role, permission);
    }

    private void require(boolean condition, String message) {
        if (!condition) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private Map<String, Object> one(String sql, Object... args) {
        var rows = db.queryForList(sql, args);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
        return rows.get(0);
    }

    private long number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    private long positive(Map<String, Object> body, String key) {
        try {
            long value = Long.parseLong(String.valueOf(body.get(key)));
            require(value > 0 && value <= 1_000_000_000L, "Use a positive integer up to 1000000000");
            return value;
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid integer");
        }
    }

    private String text(Map<String, Object> body, String key, int max) {
        String value = Objects.toString(body.get(key), "").trim();
        require(value.length() <= max, key + " is too long");
        return value;
    }

    private Map<String, Object> user(HttpSession session) {
        Object id = session.getAttribute("userId");
        if (id == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var rows = db.queryForList("SELECT id,username,role FROM users WHERE id=? AND enabled=TRUE", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return rows.get(0);
    }

    private List<String> permissions(Object role) {
        return db.queryForList("SELECT permission FROM role_permissions WHERE role=?", String.class, role);
    }

    private long authorize(HttpSession session, String permission) {
        var user = user(session);
        if (!permissions(user.get("role")).contains(permission))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return number(user, "id");
    }

    private void audit(long actor, String action, String entity, long id, String detail) {
        db.update("INSERT INTO audit_logs(actor,action,entity,entity_id,detail) VALUES (?,?,?,?,?)",
            actor, action, entity, id, detail);
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        var rows = db.queryForList("SELECT * FROM users WHERE username=? AND enabled=TRUE", text(body,"username",60));
        if (rows.isEmpty() || !passwords.matches(text(body,"password",72), (String)rows.get(0).get("password")))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        HttpSession old = request.getSession(false);
        if (old != null) old.invalidate();
        HttpSession session = request.getSession(true);
        session.setAttribute("userId", rows.get(0).get("id"));
        return me(session);
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpSession session) {
        var result = new HashMap<>(user(session));
        result.put("permissions", permissions(result.get("role")));
        result.put("restoreDays", restoreDays);
        return result;
    }

    @PostMapping("/logout")
    public void logout(HttpSession session) { session.invalidate(); }

    @GetMapping("/products")
    public List<Map<String, Object>> products(HttpSession session, @RequestParam(defaultValue="false") boolean trash) {
        authorize(session,"view");
        return db.queryForList("SELECT * FROM products WHERE deleted_at IS " + (trash ? "NOT NULL" : "NULL") + " ORDER BY id DESC");
    }

    @PostMapping("/products")
    @Transactional
    public void saveProduct(HttpSession session, @RequestBody Map<String,Object> body) {
        long actor = authorize(session,"products");
        String code = text(body,"code",60), name = text(body,"name",100);
        require(!code.isBlank() && !name.isBlank(), "Code and name are required");
        if (body.get("id") == null) {
            db.update("INSERT INTO products(code,name,specification,material,unit,note) VALUES (?,?,?,?,?,?)",
                code,name,text(body,"specification",200),text(body,"material",100),text(body,"unit",20),text(body,"note",500));
            long id = db.queryForObject("SELECT id FROM products WHERE code=?",Long.class,code);
            audit(actor,"CREATE","product",id,code);
        } else {
            long id = positive(body,"id");
            var before = one("SELECT * FROM products WHERE id=? AND deleted_at IS NULL FOR UPDATE", id);
            db.update("UPDATE products SET code=?,name=?,specification=?,material=?,unit=?,note=? WHERE id=?",
                code,name,text(body,"specification",200),text(body,"material",100),text(body,"unit",20),text(body,"note",500),id);
            audit(actor,"EDIT","product",id,"Previous code/name: "+before.get("code")+"/"+before.get("name"));
        }
    }

    @PostMapping("/products/{id}/focus")
    @Transactional
    public void focus(HttpSession session, @PathVariable long id) {
        long actor=authorize(session,"focus");
        require(db.update("UPDATE products SET important=NOT important WHERE id=? AND deleted_at IS NULL",id)==1,"Product unavailable");
        audit(actor,"TOGGLE_FOCUS","product",id,"Focus changed");
    }

    @PostMapping("/products/{id}/delete")
    @Transactional
    public void deleteProduct(HttpSession session, @PathVariable long id) {
        long actor=authorize(session,"delete");
        one("SELECT id FROM products WHERE id=? AND deleted_at IS NULL FOR UPDATE",id);
        require(db.queryForObject("SELECT COUNT(*) FROM documents WHERE product_id=?",Long.class,id)==0,"Referenced products cannot be deleted");
        db.update("UPDATE products SET deleted_at=NOW(6) WHERE id=?",id);
        audit(actor,"DELETE","product",id,"Soft deletion");
    }

    @PostMapping("/products/{id}/restore")
    @Transactional
    public void restoreProduct(HttpSession session, @PathVariable long id) {
        long actor=authorize(session,"restore");
        require(db.update("UPDATE products SET deleted_at=NULL WHERE id=? AND deleted_at>=TIMESTAMPADD(DAY,?,NOW(6))",id,-restoreDays)==1,"Recovery period expired or product is not deleted");
        audit(actor,"RESTORE","product",id,"Restored");
    }

    @GetMapping("/documents")
    public List<Map<String,Object>> documents(HttpSession session) {
        authorize(session,"view");
        return db.queryForList("SELECT d.*,p.code,p.name,u.username AS applicant_name FROM documents d JOIN products p ON p.id=d.product_id JOIN users u ON u.id=d.applicant ORDER BY d.id DESC");
    }

    @PostMapping("/documents")
    @Transactional
    public void submit(HttpSession session,@RequestBody Map<String,Object> body) {
        long actor=authorize(session,"submit");
        long product=positive(body,"product_id"), quantity=positive(body,"quantity");
        String type=text(body,"type",10), key=text(body,"request_key",36);
        require(List.of("IN","OUT").contains(type),"Invalid document type");
        require(key.matches("[a-fA-F0-9-]{36}"),"Request key is required");
        var p=one("SELECT * FROM products WHERE id=? AND deleted_at IS NULL FOR UPDATE",product);
        require(!type.equals("OUT") || number(p,"stock")>=quantity,"Insufficient stock");
        db.update("INSERT INTO documents(request_key,product_id,type,quantity,reason,applicant) VALUES (?,?,?,?,?,?)",
            key,product,type,quantity,text(body,"reason",500),actor);
        long id=db.queryForObject("SELECT id FROM documents WHERE request_key=?",Long.class,key);
        audit(actor,"SUBMIT","document",id,type+" "+quantity);
    }

    @PostMapping("/documents/{id}/review")
    @Transactional
    public void review(HttpSession session,@PathVariable long id,@RequestBody Map<String,Object> body) {
        long actor=authorize(session,"approve");
        var d=one("SELECT * FROM documents WHERE id=? AND deleted_at IS NULL FOR UPDATE",id);
        require(d.get("status").equals("PENDING"),"Document already reviewed");
        require(number(d,"applicant")!=actor,"You cannot review your own application");
        boolean approved=Boolean.TRUE.equals(body.get("approved"));
        String note=text(body,"note",500);
        require(approved || !note.isBlank(),"Rejection reason is required");
        if (approved) move(d,actor,"APPROVAL",1);
        db.update("UPDATE documents SET status=?,reviewer=?,review_note=?,reviewed_at=NOW(6) WHERE id=?",
            approved?"APPROVED":"REJECTED",actor,note,id);
        audit(actor,approved?"APPROVE":"REJECT","document",id,note);
    }

    private void move(Map<String,Object> d,long actor,String kind,int direction) {
        long product=number(d,"product_id");
        var p=one("SELECT * FROM products WHERE id=? FOR UPDATE",product);
        long delta=number(d,"quantity")*(d.get("type").equals("IN")?1:-1)*direction;
        long balance=Math.addExact(number(p,"stock"),delta);
        require(balance>=0,"Insufficient stock for this operation");
        db.update("UPDATE products SET stock=? WHERE id=?",balance,product);
        db.update("INSERT INTO movements(document_id,product_id,delta,balance,kind,actor) VALUES (?,?,?,?,?,?)",
            number(d,"id"),product,delta,balance,kind,actor);
    }

    @PostMapping("/documents/{id}/delete")
    @Transactional
    public void deleteDocument(HttpSession session,@PathVariable long id,@RequestBody Map<String,Object> body) {
        long actor=authorize(session,"delete");
        var d=one("SELECT * FROM documents WHERE id=? AND deleted_at IS NULL FOR UPDATE",id);
        String reason=text(body,"reason",500);
        require(!reason.isBlank(),"Deletion reason is required");
        require(List.of("PENDING","REJECTED").contains(d.get("status")),"Recorded documents must remain in the history");
        db.update("UPDATE documents SET deleted_at=NOW(6) WHERE id=?",id);
        audit(actor,"DELETE","document",id,reason);
    }

    @PostMapping("/documents/{id}/restore")
    @Transactional
    public void restoreDocument(HttpSession session,@PathVariable long id) {
        long actor=authorize(session,"restore");
        var d=one("SELECT *, reversed_at>=TIMESTAMPADD(DAY,?,NOW(6)) AS recoverable FROM documents WHERE id=? FOR UPDATE",-restoreDays,id);
        if (d.get("status").equals("REVERSED")) {
            authorize(session,"approve");
            require(Boolean.TRUE.equals(d.get("recoverable")) || (d.get("recoverable") instanceof Number value && value.intValue()==1),"Recovery period expired");
            move(d,actor,"RESTORATION",1);
            db.update("UPDATE documents SET status='APPROVED',reversed_at=NULL WHERE id=?",id);
            audit(actor,"RESTORE_REVERSAL","document",id,"Reapplied original movement");
            return;
        }
        require(db.update("UPDATE documents SET deleted_at=NULL WHERE id=? AND deleted_at>=TIMESTAMPADD(DAY,?,NOW(6))",id,-restoreDays)==1,"Recovery period expired or document is not deleted");
        audit(actor,"RESTORE","document",id,"Restored");
    }

    @PostMapping("/documents/{id}/reverse")
    @Transactional
    public void reverse(HttpSession session,@PathVariable long id,@RequestBody Map<String,Object> body) {
        long actor=authorize(session,"approve");
        var d=one("SELECT * FROM documents WHERE id=? AND deleted_at IS NULL FOR UPDATE",id);
        require(d.get("status").equals("APPROVED"),"Only approved documents can be reversed");
        String reason=text(body,"reason",500);
        require(!reason.isBlank(),"Reversal reason is required");
        move(d,actor,"REVERSAL",-1);
        db.update("UPDATE documents SET status='REVERSED',reversed_at=NOW(6) WHERE id=?",id);
        audit(actor,"REVERSE","document",id,reason);
    }

    @GetMapping("/movements")
    public List<Map<String,Object>> movements(HttpSession session) {
        authorize(session,"view");
        return db.queryForList("SELECT m.*,p.code,p.name,u.username FROM movements m JOIN products p ON p.id=m.product_id JOIN users u ON u.id=m.actor ORDER BY m.id DESC");
    }

    @GetMapping("/logs")
    public List<Map<String,Object>> logs(HttpSession session) {
        authorize(session,"logs");
        return db.queryForList("SELECT l.*,u.username FROM audit_logs l JOIN users u ON u.id=l.actor ORDER BY l.id DESC");
    }

    @GetMapping("/statistics")
    public List<Map<String,Object>> statistics(HttpSession session,@RequestParam String start,@RequestParam String end) {
        authorize(session,"view");
        var from=java.time.LocalDate.parse(start);
        var to=java.time.LocalDate.parse(end);
        require(!to.isBefore(from),"Invalid date range");
        return db.queryForList("""
            SELECT p.id,p.code,p.name,p.unit,p.stock,p.important,
            COALESCE(SUM(d.quantity),0) AS outbound_quantity,COUNT(d.id) AS outbound_count,
            MAX(d.reviewed_at) AS last_outbound
            FROM products p LEFT JOIN documents d ON d.product_id=p.id
            AND d.type='OUT' AND d.status='APPROVED' AND d.reviewed_at>=? AND d.reviewed_at<?
            WHERE p.deleted_at IS NULL GROUP BY p.id ORDER BY p.code
            """,from.toString(),to.plusDays(1).toString());
    }

    @GetMapping("/users")
    public List<Map<String,Object>> users(HttpSession session) {
        authorize(session,"users");
        return db.queryForList("SELECT id,username,role,enabled FROM users ORDER BY id");
    }

    @PostMapping("/users")
    @Transactional
    public void saveUser(HttpSession session,@RequestBody Map<String,Object> body) {
        long actor=authorize(session,"users");
        // Lock accounts during edits so two administrators cannot disable the last admin concurrently.
        db.queryForList("SELECT id FROM users ORDER BY id FOR UPDATE");
        String role=text(body,"role",30), username=text(body,"username",60), password=text(body,"password",72);
        require(ROLES.contains(role) && !username.isBlank(),"Invalid account");
        boolean enabled=Boolean.TRUE.equals(body.get("enabled"));
        if (body.get("id")==null) {
            require(password.length()>=12,"Password must have at least 12 characters");
            db.update("INSERT INTO users(username,password,role,enabled) VALUES (?,?,?,?)",username,passwords.encode(password),role,enabled);
            audit(actor,"CREATE","user",db.queryForObject("SELECT id FROM users WHERE username=?",Long.class,username),role);
        } else {
            long id=positive(body,"id");
            one("SELECT id FROM users WHERE id=?",id);
            db.update("UPDATE users SET username=?,role=?,enabled=? WHERE id=?",username,role,enabled,id);
            if (!password.isEmpty()) {
                require(password.length()>=12,"Password must have at least 12 characters");
                db.update("UPDATE users SET password=? WHERE id=?",passwords.encode(password),id);
            }
            audit(actor,"EDIT","user",id,role+" enabled="+enabled);
        }
        require(db.queryForObject("SELECT COUNT(*) FROM users WHERE role='ADMIN' AND enabled=TRUE",Long.class)>0,"Keep at least one enabled administrator");
    }

    @GetMapping("/permissions")
    public Map<String,Object> rolePermissions(HttpSession session) {
        authorize(session,"permissions");
        return Map.of("roles",ROLES,"available",PERMISSIONS,"grants",db.queryForList("SELECT * FROM role_permissions"));
    }

    @PostMapping("/permissions/{role}")
    @Transactional
    public void setPermissions(HttpSession session,@PathVariable String role,@RequestBody List<String> grants) {
        long actor=authorize(session,"permissions");
        require(user(session).get("role").equals("ADMIN"),"Only administrators may grant permissions");
        require(ROLES.contains(role) && PERMISSIONS.containsAll(grants),"Invalid permission");
        require(role.equals("ADMIN") || (!grants.contains("users") && !grants.contains("permissions")),"Account and permission management remain administrator responsibilities");
        require(!role.equals("ADMIN") || grants.containsAll(List.of("users","permissions","view")),"Keep administrator management permissions");
        one("SELECT name FROM roles WHERE name=? FOR UPDATE",role);
        db.update("DELETE FROM role_permissions WHERE role=?",role);
        grant(role,new ArrayList<>(new LinkedHashSet<>(grants)));
        audit(actor,"PERMISSIONS","role",0,role+" "+String.join(",",grants));
    }
}
