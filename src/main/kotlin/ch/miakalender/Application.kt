package ch.miakalender

import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.annotation.Bean
import java.time.Clock

@SpringBootApplication(exclude = [UserDetailsServiceAutoConfiguration::class])
class Application {
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}

fun main(args: Array<String>) {
    val app = SpringApplicationBuilder(Application::class.java)
    if (args.firstOrNull() == "accounts") {
        app.web(WebApplicationType.NONE).logStartupInfo(false)
            .run("--spring.main.banner-mode=off", "--logging.level.root=ERROR").use {
                it.getBean(AccountCommands::class.java).run(args.drop(1))
            }
    } else {
        app.run(*args)
    }
}
