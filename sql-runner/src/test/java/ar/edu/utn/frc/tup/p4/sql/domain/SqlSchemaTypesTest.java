package ar.edu.utn.frc.tup.p4.sql.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SqlSchemaTypesTest {

    @Test
    void keepsTheOrderOfTheTablesAndTheTypeOfEachColumnAsWritten() {
        SqlSchemaTypes types = SqlSchemaTypes.of("CREATE TABLE department (id INT IDENTITY(1,1) PRIMARY KEY,"
                + " name NVARCHAR(50) NOT NULL);\n"
                + "create table [dbo].[Employee] (id int primary key, [Full Name] varchar(60) null,"
                + " salary DECIMAL(10, 2) DEFAULT 0, ratio DOUBLE PRECISION, born DATE,"
                + " CONSTRAINT fk FOREIGN KEY (id) REFERENCES department(id), CHECK (salary IN (1, 2)))");

        assertThat(types.tableOrder()).containsExactly("department", "Employee");
        assertThat(types.typeOf("DEPARTMENT", "ID")).contains("INT");
        assertThat(types.typeOf("department", "name")).contains("NVARCHAR(50)");
        assertThat(types.typeOf("employee", "full name")).contains("varchar(60)");
        assertThat(types.typeOf("employee", "salary")).contains("DECIMAL(10,2)");
        assertThat(types.typeOf("employee", "ratio")).contains("DOUBLE PRECISION");
        assertThat(types.typeOf("employee", "born")).contains("DATE");
    }

    @Test
    void constraintsOfTheTableAreNotColumns() {
        SqlSchemaTypes types = SqlSchemaTypes.of("CREATE TABLE t (a INT, b INT, PRIMARY KEY (a, b),"
                + " UNIQUE (a), FOREIGN KEY (b) REFERENCES u(x), CHECK (a > 0))");

        assertThat(types.typeOf("t", "a")).contains("INT");
        assertThat(types.typeOf("t", "primary")).isEmpty();
        assertThat(types.typeOf("t", "unique")).isEmpty();
        assertThat(types.typeOf("t", "foreign")).isEmpty();
        assertThat(types.typeOf("t", "check")).isEmpty();
    }

    @Test
    void aColumnThatIsNotDeclaredInACreateTableHasNoType() {
        SqlSchemaTypes types = SqlSchemaTypes.of("CREATE TABLE t (a INT); ALTER TABLE t ADD b INT");

        assertThat(types.typeOf("t", "b")).isEmpty();
        assertThat(types.typeOf("nope", "a")).isEmpty();
    }

    @Test
    void aScriptThatCanNotBeTokenizedGivesNothing() {
        SqlSchemaTypes types = SqlSchemaTypes.of("CREATE TABLE t (a 'INT)");

        assertThat(types.tableOrder()).isEmpty();
    }
}
