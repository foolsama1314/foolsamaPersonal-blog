package blog;
import java.time.Instant;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
@SpringBootApplication
@RestController
@RequestMapping("/api")
public class Blog {
 public static void main(String[] args){SpringApplication.run(Blog.class,args);}
 final JdbcTemplate db; final String password; final SecretKeySpec key;
 Blog(JdbcTemplate db,@Value("${blog.password}") String password,@Value("${blog.secret}") String secret){this.db=db;this.password=password;if(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<32||password.length()<12)throw new IllegalArgumentException("Use JWT secret >=32 bytes and password >=12 chars");this.key=new SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8),"HmacSHA256");}
 @Bean JwtDecoder decoder(){return NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();}
 @Bean SecurityFilterChain security(HttpSecurity h)throws Exception{return h.csrf(c->c.disable()).sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)).authorizeHttpRequests(a->a.requestMatchers("/api/admin/**").authenticated().requestMatchers("/api/**").permitAll().anyRequest().denyAll()).oauth2ResourceServer(o->o.jwt(j->{})).build();}
 @PostMapping("/login") Map<String,String> login(@RequestBody Map<String,String> body){if(!"admin".equals(body.get("username"))||!java.security.MessageDigest.isEqual(password.getBytes(),Objects.toString(body.get("password"),"").getBytes()))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);var now=Instant.now();var claims=JwtClaimsSet.builder().subject("admin").issuedAt(now).expiresAt(now.plusSeconds(3600)).build();var token=new NimbusJwtEncoder(new ImmutableSecret<>(key)).encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims));return Map.of("token",token.getTokenValue());}
 @GetMapping("/posts") Object posts(){return db.queryForList("SELECT id,title,summary,category,tags,created_at FROM posts WHERE published=true ORDER BY created_at DESC");}
 @GetMapping("/posts/{id}") Object post(@PathVariable long id){var rows=db.queryForList("SELECT * FROM posts WHERE id=? AND published=true",id);if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);return rows.get(0);}
 @GetMapping("/posts/{id}/comments") Object comments(@PathVariable long id){return db.queryForList("SELECT c.nickname,c.content,c.created_at FROM comments c JOIN posts p ON p.id=c.post_id WHERE p.published=true AND c.approved=true AND p.id=? ORDER BY c.id DESC",id);}
 String field(Map<String,Object> m,String k,int max){String v=Objects.toString(m.get(k),"").trim();if(v.isEmpty()||v.length()>max)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,k);return v;}
 @PostMapping("/posts/{id}/comments") void comment(@PathVariable long id,@RequestBody Map<String,Object> m){post(id);db.update("INSERT INTO comments(post_id,nickname,content) VALUES(?,?,?)",id,field(m,"nickname",80),field(m,"content",1000));}
 @GetMapping("/friends") Object friends(){return db.queryForList("SELECT * FROM friends ORDER BY id");}
 @GetMapping("/admin/posts") Object all(){return db.queryForList("SELECT * FROM posts ORDER BY id DESC");}
 @PostMapping("/admin/posts") void create(@RequestBody Map<String,Object> m){db.update("INSERT INTO posts(title,summary,content,category,tags,published) VALUES(?,?,?,?,?,?)",field(m,"title",200),field(m,"summary",500),field(m,"content",1000000),field(m,"category",80),field(m,"tags",255),Boolean.TRUE.equals(m.get("published")));}
 @PutMapping("/admin/posts/{id}") void update(@PathVariable long id,@RequestBody Map<String,Object> m){db.update("UPDATE posts SET title=?,summary=?,content=?,category=?,tags=?,published=? WHERE id=?",field(m,"title",200),field(m,"summary",500),field(m,"content",1000000),field(m,"category",80),field(m,"tags",255),Boolean.TRUE.equals(m.get("published")),id);}
 @DeleteMapping("/admin/posts/{id}") void delete(@PathVariable long id){db.update("DELETE FROM posts WHERE id=?",id);}
 @GetMapping("/admin/comments") Object allComments(){return db.queryForList("SELECT * FROM comments ORDER BY id DESC");}
 @PutMapping("/admin/comments/{id}") void approve(@PathVariable long id){db.update("UPDATE comments SET approved=true WHERE id=?",id);}
 @DeleteMapping("/admin/comments/{id}") void removeComment(@PathVariable long id){db.update("DELETE FROM comments WHERE id=?",id);}
 @PostMapping("/admin/friends") void friend(@RequestBody Map<String,Object> m){String url=field(m,"url",500);if(!url.startsWith("https://")&&!url.startsWith("http://"))throw new ResponseStatusException(HttpStatus.BAD_REQUEST);db.update("INSERT INTO friends(name,url,description) VALUES(?,?,?)",field(m,"name",100),url,field(m,"description",255));}
 @DeleteMapping("/admin/friends/{id}") void removeFriend(@PathVariable long id){db.update("DELETE FROM friends WHERE id=?",id);}
}
