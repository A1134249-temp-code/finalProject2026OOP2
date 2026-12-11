package battle;

import java.util.Optional;
import java.util.Scanner;

/** 以 Scanner 從 Console 讀取玩家指令。 */
public class ConsoleCommandSource implements CommandSource {

    private final Scanner scanner;

    public ConsoleCommandSource(Scanner scanner) {
        this.scanner = scanner;
    }

    @Override
    public Optional<String> nextCommand(BattleContext context) {
        System.out.print("指令> ");
        System.out.flush();
        if (!scanner.hasNextLine()) {
            return Optional.empty();
        }
        return Optional.of(scanner.nextLine());
    }
}
